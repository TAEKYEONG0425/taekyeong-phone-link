package com.taekyeong.phonelink

import android.content.Context
import android.content.Intent

/**
 * 앱을 패키지 이름으로 여는 유일한 자리 (v4.4.5).
 *
 * 링콩은 원래 "사람처럼 화면을 보고 누르는" 앱이라 앱을 코드로 띄우지 않았다
 * ([Tools]의 첫 주석). 그런데 홈허브 릴레이(v4.3.0)는 주인이 폰 앞에 없을 때
 * 도는 일이고, 명령이 들어온 순간 앞에 떠 있는 화면이 링콩의 홈허브 탭 그 자체일
 * 수 있다 — 그때 화면에서 앱을 찾아 들어가라고 하면 첫 걸음부터 막힌다.
 *
 * 그래서 홈허브 릴레이로 온 명령에만 `open_app`([Tools])을 주고, 이 객체가
 * `getLaunchIntentForPackage` + `FLAG_ACTIVITY_NEW_TASK`로 대상을 띄운다. 주인의
 * 채팅에는 이 도구가 가지 않는다(사람식 조작 그대로).
 *
 * 안전:
 * - 금융 앱은 열지 않는다([FinanceGuard]) — 부르는 쪽([ToolExecutor])이 먼저 막는다.
 * - 패키지 형식은 [HomeHubRelay.packageProblem]으로 검사한다.
 * - 설치돼 있지 않거나 실행 화면이 없으면 예외 대신 한 줄 실패로 돌려준다 —
 *   홈허브에 "왜 안 됐는지"가 결과로 가야 큐가 조용히 비지 않는다.
 */
object AppLauncher {

    /** 앱을 띄운 뒤 그 앱이 앞으로 올 때까지 기다리는 시간. */
    const val FOREGROUND_WAIT_MS = 2_500L

    /** 한 마디 결과. [short]는 채팅·오버레이에 쓰는 한 줄. */
    class Result(val ok: Boolean, val message: String, val short: String)

    /** 이 패키지가 설치돼 있고 실행 화면이 있는가. */
    fun canOpen(ctx: Context, pkg: String): Boolean = launchIntent(ctx, pkg) != null

    private fun launchIntent(ctx: Context, pkg: String): Intent? = try {
        ctx.packageManager.getLaunchIntentForPackage(pkg)
    } catch (t: Throwable) {
        null
    }

    /**
     * 앱 하나를 띄운다. 성공해도 화면이 넘어왔다는 뜻은 아니다([waitForForeground]).
     */
    fun open(ctx: Context, pkg: String): Result {
        val intent = launchIntent(ctx, pkg)
        val name = FinanceGuard.appName(ctx, pkg)
        if (intent == null) {
            return Result(
                false,
                "「$name」 앱을 열 수 없어요. 설치돼 있지 않거나 실행 화면이 없어요(패키지 $pkg).",
                "앱 열기 실패 · $name"
            )
        }
        // 서비스·오버레이에서 띄우므로 새 작업으로 연다. 이 플래그가 없으면
        // 액티비티가 아닌 곳에서 startActivity가 예외로 끝난다.
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            ctx.startActivity(intent)
            Result(true, "「$name」 앱을 열었어요.", "앱 열기 · $name")
        } catch (t: Throwable) {
            Result(
                false,
                "「$name」 앱을 띄우지 못했어요(${t.javaClass.simpleName}). 홈으로 나간 뒤 화면에서 찾아 열어 볼게요.",
                "앱 열기 실패 · $name"
            )
        }
    }

    /**
     * 홈허브 릴레이가 명령을 실행하기 전에 부른다.
     *
     * 1. 지금 앞이 링콩 자신(홈허브 탭·설정)이면 먼저 홈으로 나간다 — 링콩 화면
     *    위로 다른 앱을 띄우면 접근성 루트가 링콩 창에 남아 첫 화면 읽기부터 틀어진다.
     * 2. 대상을 띄우고 [waitForForeground]로 화면이 넘어왔는지 확인한다.
     * 3. 안 넘어오면(제조사 런처가 백그라운드 실행을 막는 경우) 홈에서 한 번 더 띄운다.
     */
    fun openForRelay(
        ctx: Context,
        svc: PhoneLinkAccessibilityService,
        pkg: String
    ): Result {
        val own = ctx.packageName
        if (PhoneLinkAccessibilityService.currentPackage() == own) {
            svc.goHome()
            sleep(600)
        }
        var result = open(ctx, pkg)
        if (result.ok && waitForForeground(pkg)) return result
        if (!result.ok) return result
        // 한 번 더: 홈에 나가서 띄운다.
        svc.goHome()
        sleep(400)
        result = open(ctx, pkg)
        if (result.ok && waitForForeground(pkg)) return result
        return Result(
            false,
            "「${FinanceGuard.appName(ctx, pkg)}」 앱은 띄웠지만 화면이 넘어오지 않았어요. 다음 명령에서 다시 시도할게요.",
            "앱 열기 확인 실패"
        )
    }

    /**
     * [pkg]가 앞으로 올 때까지 잠깐 기다린다. 링콩 자신의 창은 앞으로 온 것으로
     * 치지 않는다(오버레이가 포커스를 가져갈 수 있다).
     */
    fun waitForForeground(pkg: String, timeoutMs: Long = FOREGROUND_WAIT_MS): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (PhoneLinkAccessibilityService.currentPackage() == pkg) return true
            sleep(150)
        }
        return PhoneLinkAccessibilityService.currentPackage() == pkg
    }

    private fun sleep(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }
}
