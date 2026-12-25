package com.taekyeong.phonelink

/**
 * 앱 버전 한 곳 (v5.0.13).
 *
 * 버전은 `app/build.gradle.kts`의 `versionName`·`versionCode`가 기준인데, 밖으로 나가는
 * 문자열(User-Agent)은 지금까지 파일마다 따로 적혀 있었다 — 4.7.3으로 올릴 때 네 곳을
 * 손으로 고쳐야 했고, 하나를 빠뜨리면 서버 쪽 기록에는 예전 버전이 남는다. 여기 한
 * 값만 고치면 [UA]를 쓰는 모든 요청이 같은 버전을 말한다.
 *
 * `versionName`과 이 값이 어긋나지 않게 올린다(테스트 [LinkongVersionTest]가 확인).
 */
object LinkongVersion {

    /** `app/build.gradle.kts`의 `versionName`. */
    const val NAME = "5.0.13"

    /** `app/build.gradle.kts`의 `versionCode`. */
    const val CODE = 65

    /** 요청에 붙는 User-Agent — 어느 빌드가 보냈는지 서버가 알아보게. */
    const val UA = "Linkong/5.0.13 (Android)"
}
