package com.taekyeong.phonelink

import android.content.Context
import org.json.JSONObject

/**
 * Executes one tool call. Every guard lives here, before any hand or eye moves:
 * stop, lock, eye switch, control switch, finance app.
 */
object ToolExecutor {

    /**
     * [shot] is the frame taken together with a screen read. The engine decides
     * how it travels to the model; nothing else in the app sees the bytes.
     */
    class Out(
        val json: String,
        val short: String,
        val fatal: Boolean = false,
        val shot: ScreenShot? = null
    )

    private fun err(msg: String, fatal: Boolean = false): Out =
        Out(JSONObject().put("ok", false).put("error", msg).toString(), msg, fatal)

    /** An answer for a call that was never run, so the turn still gets its response. */
    fun refused(msg: String): Out = err(msg, true)

    /** A soft "do it differently" answer: the run keeps going. */
    fun hint(msg: String): Out = Out(
        JSONObject().put("ok", false).put("error", msg).put("retry", "different").toString(),
        msg,
        false
    )

    fun execute(svc: PhoneLinkAccessibilityService, name: String, args: JSONObject): Out {
        val ctx: Context = svc.applicationContext

        if (Prefs.stopped(ctx)) return err("정지 상태입니다. 재개는 폰 주인만 할 수 있습니다.", true)
        if (!Gate.isUnlocked(ctx)) return err("잠금 상태입니다. 생체 해제가 필요합니다.", true)
        if (!Prefs.eyeOn(ctx)) return err("눈(보기)이 꺼져 있습니다.", true)

        val pkg = PhoneLinkAccessibilityService.currentPackage()
        if (FinanceGuard.gate(ctx, pkg)) return err(FinanceGuard.message(), true)
        // Our own window is not something the AI reads or presses: the panel's
        // 보내기 button lives there, and only the owner's finger may press it.
        if (pkg == ctx.packageName) {
            return hint("지금 앞에 금콩 링크 창이 있습니다. 다른 앱으로 돌아간 뒤 다시 시도하세요.")
        }

        // Waiting, reading and the room read move nothing on screen, so they are
        // allowed in view-only mode. Everything that touches the screen is not.
        val viewOnlyAllowed = name == "get_screen_state" || name == "wait_seconds" ||
            name == "fetch_office_messages"
        if (!viewOnlyAllowed && !Prefs.controlOn(ctx)) {
            return err("보기 전용 모드입니다. 제어를 켜야 누르거나 입력할 수 있습니다.", true)
        }

        return when (name) {

            "get_screen_state" -> {
                svc.flashBadge()
                val result = svc.readScreen()
                val json = result.first
                val okFlag = try {
                    JSONObject(json).optBoolean("ok", false)
                } catch (e: Exception) {
                    false
                }
                if (!okFlag) {
                    err("화면을 읽지 못했습니다. 잠금·권한을 확인해 주세요.", true)
                } else {
                    val shot = if (Prefs.visionMode(ctx) == Prefs.VISION_TEXT) null else svc.captureForVision()
                    val merged = if (shot == null) withPrivacyNote(json) else withVision(json, shot, svc)
                    val short = "화면 읽기 · 항목 ${result.second.size}개" +
                        (if (shot != null) " + 사진" else "")
                    Out(merged, short, false, shot)
                }
            }

            "wait_seconds" -> {
                // A fraction of a second is enough after most presses; a loading
                // screen does not need a whole second of sleep to start moving.
                val seconds = args.optDouble("seconds", 1.0).coerceIn(0.3, 5.0)
                try {
                    Thread.sleep((seconds * 1000.0).toLong())
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
                val label = if (seconds == Math.floor(seconds)) {
                    seconds.toInt().toString()
                } else {
                    String.format(java.util.Locale.US, "%.1f", seconds)
                }
                Out(
                    JSONObject().put("ok", true).put("waited", seconds).toString(),
                    "$label 초 기다림 — 이제 화면을 다시 읽으세요"
                )
            }

            "click_node" -> {
                val id = args.optInt("node_id", -1)
                var ref = svc.nodeById(id)
                if (ref == null) {
                    svc.readScreen()
                    ref = svc.nodeById(id)
                }
                if (ref == null) {
                    err("화면에 $id 번 항목이 없습니다. 화면을 다시 읽어 주세요.")
                } else {
                    svc.flashBadge()
                    val clicked = svc.clickNode(ref)
                    Out(
                        JSONObject().put("ok", clicked).put("clicked", ref.label.take(60)).toString(),
                        if (clicked) "'${ref.label.take(24)}' 누름" else "'${ref.label.take(24)}' 누르기 실패"
                    )
                }
            }

            "click_by_text" -> {
                val text = args.optString("text", "").trim()
                val exact = args.optBoolean("exact", false)
                if (text.isEmpty()) {
                    err("찾을 이름이 비어 있습니다.")
                } else {
                    val matches = svc.findRefsByText(text, exact)
                    when {
                        matches.isEmpty() -> err("화면에서 '$text' 항목을 찾지 못했습니다. 다시 읽어 보세요.")
                        matches.size > 1 -> err(
                            "'$text'와 같은 이름이 ${matches.size}개 있습니다. 멈추고 주인에게 어느 것인지 물어보세요.",
                            true
                        )
                        else -> {
                            svc.flashBadge()
                            val clicked = svc.clickNode(matches[0])
                            Out(
                                JSONObject().put("ok", clicked).put("clicked", matches[0].label.take(60)).toString(),
                                if (clicked) "'${matches[0].label.take(24)}' 누름" else "'${matches[0].label.take(24)}' 누르기 실패"
                            )
                        }
                    }
                }
            }

            "tap_xy" -> {
                val x = args.optInt("x", -1)
                val y = args.optInt("y", -1)
                val dm = svc.resources.displayMetrics
                if (x < 0 || y < 0 || x > dm.widthPixels || y > dm.heightPixels) {
                    err("좌표가 화면 밖입니다. (${dm.widthPixels}x${dm.heightPixels})")
                } else {
                    svc.flashBadge()
                    val tapped = svc.tap(x, y)
                    Out(JSONObject().put("ok", tapped).toString(), "($x, $y) 누름")
                }
            }

            "scroll" -> {
                val dir = args.optString("direction", "down")
                svc.flashBadge()
                val done = svc.scrollBy(dir)
                Out(JSONObject().put("ok", done).toString(), "스크롤 $dir")
            }

            "swipe" -> {
                val x1 = args.optInt("x1", 0)
                val y1 = args.optInt("y1", 0)
                val x2 = args.optInt("x2", 0)
                val y2 = args.optInt("y2", 0)
                val dur = args.optInt("duration_ms", 300).toLong()
                svc.flashBadge()
                val done = svc.swipe(x1, y1, x2, y2, dur)
                Out(JSONObject().put("ok", done).toString(), "밀기 ($x1,$y1)→($x2,$y2)")
            }

            "drag" -> {
                val x1 = args.optInt("x1", 0)
                val y1 = args.optInt("y1", 0)
                val x2 = args.optInt("x2", 0)
                val y2 = args.optInt("y2", 0)
                val dur = args.optInt("duration_ms", 600).toLong()
                svc.flashBadge()
                val done = svc.drag(x1, y1, x2, y2, dur)
                Out(JSONObject().put("ok", done).toString(), "끌기 ($x1,$y1)→($x2,$y2)")
            }

            "edit_text" -> {
                val id = args.optInt("node_id", -1)
                val text = args.optString("text", "")
                svc.flashBadge()
                val done = svc.setTextAt(id, text)
                Out(
                    JSONObject().put("ok", done).toString(),
                    if (done) "입력칸에 글자 넣음 (${text.take(20)})" else "입력 실패"
                )
            }

            "go_back" -> {
                svc.flashBadge()
                val done = svc.goBack()
                Out(JSONObject().put("ok", done).toString(), "뒤로")
            }

            "go_home" -> {
                svc.flashBadge()
                val done = svc.goHome()
                Out(JSONObject().put("ok", done).toString(), "홈")
            }

            // Read only: no screen is touched. The room's send confirmation is
            // taken into OfficeClient's memory and never enters this result, so
            // this tool cannot speak in the room.
            "fetch_office_messages" -> {
                val limit = args.optInt("limit", 20)
                val keyword = args.optString("keyword", "")
                val since = when (val raw = args.opt("since")) {
                    null -> null
                    is Number -> raw.toLong()
                    else -> raw.toString().trim().toLongOrNull()
                }
                val result = OfficeClient.fetch(ctx, limit, keyword, since)
                Out(result.json, result.short, false)
            }

            else -> err("허용되지 않은 도구입니다: $name", true)
        }
    }

    /**
     * When the lens stayed shut for privacy, the model is told why in the same
     * answer, so it asks the owner to type instead of tapping blind.
     */
    private fun withPrivacyNote(json: String): String {
        val why = ScreenShotter.blockedReason
        if (why.isEmpty()) {
            return try {
                val o = JSONObject(json)
                if (o.optBoolean("protected", false)) {
                    o.put(
                        "privacy",
                        "비밀번호·OTP 화면입니다. 입력값은 ${ScreenReader.PROTECTED}로 가려지고 사진도 찍지 않습니다."
                    )
                    o.toString()
                } else {
                    json
                }
            } catch (e: Exception) {
                json
            }
        }
        return try {
            val o = JSONObject(json)
            o.put("privacy", why)
            o.put("privacy_note", "주인이 직접 입력해야 하는 단계입니다. 비밀번호·인증번호는 대신 넣지 마세요.")
            o.toString()
        } catch (e: Exception) {
            json
        }
    }

    /**
     * Tells the model, inside the tool result it reads, that a picture of this
     * same screen is attached and how the picture's pixels map onto the real
     * screen, so a tap it measures on the image lands where it aimed.
     */
    private fun withVision(json: String, shot: ScreenShot, svc: PhoneLinkAccessibilityService): String {
        return try {
            val o = JSONObject(json)
            val dm = svc.resources.displayMetrics
            val v = JSONObject()
            v.put("image", true)
            v.put("mimeType", "image/jpeg")
            v.put("imageW", shot.width)
            v.put("imageH", shot.height)
            v.put("screenW", dm.widthPixels)
            v.put("screenH", dm.heightPixels)
            v.put("scaleX", ScreenShotter.fmt(shot.scaleX(dm.widthPixels)))
            v.put("scaleY", ScreenShotter.fmt(shot.scaleY(dm.heightPixels)))
            v.put("note", ScreenShotter.mapNote(shot, dm.widthPixels, dm.heightPixels))
            o.put("vision", v)
            o.toString()
        } catch (e: Exception) {
            json
        }
    }
}
