package com.taekyeong.phonelink

/**
 * A background thread that cannot take the app down with it.
 *
 * An uncaught exception in a plain `Thread` — a room read, a model list, a
 * button's network call — reaches the default handler and kills the whole
 * process, chat panel and all. Every such thread in this app now goes through
 * here: whatever it throws is caught, written to [CrashCatcher] and left
 * behind, and the caller's next line simply does not arrive.
 */
object Bg {

    fun start(name: String, block: () -> Unit): Thread {
        val t = Thread({
            try {
                block()
            } catch (e: Throwable) {
                CrashCatcher.noteGlobal("백그라운드 작업: $name", e)
            }
        }, "linkong-$name")
        t.isDaemon = true
        t.start()
        return t
    }
}
