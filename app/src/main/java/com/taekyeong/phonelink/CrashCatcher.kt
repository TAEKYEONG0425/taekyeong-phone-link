package com.taekyeong.phonelink

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The app's own black box.
 *
 * A crash in any thread used to take the whole app with it and leave the owner
 * with nothing but Samsung's "링콩에 버그가 있어 앱을 종료했습니다" dialog — the
 * reason stayed inside logcat, which nobody reads on a phone. So every fatal
 * exception is written here first, synchronously, before the system's own
 * handler gets it: the class, the message, the stack and the moment, ready to
 * be read in settings (⚙️ → 맨 아래) and copied with one press.
 *
 * It also counts crashes that come right after a start. Two of those in a row
 * are not a coincidence, so the next launch opens in **안전 모드**: the office
 * WebView and the 3D pet's WebView are left out, the rest of the app still
 * works, and the screen says what happened. That way a crash in WebView
 * (native, uncatchable) can never keep the app from opening at all.
 *
 * Small, already-handled failures are written too ([note]), because a guard
 * that catches something still has to leave a trace to be worth anything.
 */
object CrashCatcher {

    private const val FILE = "linkong_crash"

    private const val K_STACK = "last_crash_stack"
    private const val K_AT = "last_crash_at"
    private const val K_THREAD = "last_crash_thread"
    private const val K_WHERE = "last_crash_where"
    private const val K_SEEN = "crash_seen_at"
    private const val K_BOOT_AT = "boot_at"
    private const val K_FAST = "fast_crash_count"
    private const val K_SAFE = "safe_mode"
    private const val K_NOTES = "notes"
    private const val K_BUILD = "known_build"

    /** A crash this soon after the process started counts as a startup crash. */
    private const val STARTUP_WINDOW_MS = 90_000L

    /** Two startup crashes in a row and the next start leaves the WebViews out. */
    private const val SAFE_MODE_AFTER = 2

    /** The process has run this long without dying, so the count starts over. */
    private const val HEALTHY_AFTER_MS = 45_000L

    private const val MAX_STACK = 24_000
    private const val MAX_NOTES = 8

    private val lock = Any()

    /** Application context, kept for [noteGlobal] where no Context is at hand. */
    @Volatile
    private var app: Context? = null

    private fun sp(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun install(ctx: Context) {
        val context = ctx.applicationContext
        app = context
        val s = sp(context)
        synchronized(lock) {
            val build = versionName(context)
            val seen = s.getString(K_BUILD, "").orEmpty()
            val editor = s.edit()
                .putLong(K_BOOT_AT, System.currentTimeMillis())
                .putString(K_BUILD, build)
            // A new build is a new chance: the startup-crash streak and 안전
            // 모드 belong to the build that crashed, not to one that has never
            // run yet. The crash record itself is kept.
            if (seen.isNotEmpty() && seen != build) {
                editor.putBoolean(K_SAFE, false).putInt(K_FAST, 0)
            }
            editor.commit()
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        if (previous is Saver) return
        Thread.setDefaultUncaughtExceptionHandler(Saver(context, previous))
    }

    /**
     * The system's last call before the process dies. It writes the trace with
     * `commit()` — an `apply()` here would be lost — and only then hands the
     * thread back to whoever was handling it before (the platform's own handler,
     * which shows the crash dialog).
     */
    private class Saver(
        private val ctx: Context,
        private val previous: Thread.UncaughtExceptionHandler?
    ) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) {
            try {
                record(ctx, t.name, e, "치명적 오류 · 앱이 종료되었습니다", fatal = true)
            } catch (ignored: Throwable) {
                // The handler must never throw a second time.
            }
            try {
                previous?.uncaughtException(t, e)
            } catch (ignored: Throwable) {
                android.os.Process.killProcess(android.os.Process.myPid())
            }
        }
    }

    /** Writes one crash. Synchronous on purpose: the process may not live long. */
    fun record(ctx: Context, threadName: String, e: Throwable, where: String, fatal: Boolean) {
        val stack = traceOf(e)
        val now = System.currentTimeMillis()
        val s = sp(ctx)
        synchronized(lock) {
            val bootAt = s.getLong(K_BOOT_AT, 0L)
            val editor = s.edit()
                .putString(K_STACK, stack)
                .putLong(K_AT, now)
                .putString(K_THREAD, threadName)
                .putString(K_WHERE, where + " · v" + versionName(ctx))
            if (fatal && bootAt > 0L && now - bootAt < STARTUP_WINDOW_MS) {
                val n = s.getInt(K_FAST, 0) + 1
                editor.putInt(K_FAST, n)
                if (n >= SAFE_MODE_AFTER) editor.putBoolean(K_SAFE, true)
            }
            editor.commit()
        }
    }

    /** A failure that was caught. It still leaves a line, so a guard is visible. */
    fun note(ctx: Context, where: String, e: Throwable) {
        try {
            val s = sp(ctx)
            val line = stamp() + " · " + where + " · " + e.javaClass.simpleName + ": " +
                (e.message ?: "").take(160)
            synchronized(lock) {
                val old = s.getString(K_NOTES, "").orEmpty()
                val lines = (old.split('\n').filter { it.isNotBlank() } + line)
                    .takeLast(MAX_NOTES)
                s.edit().putString(K_NOTES, lines.joinToString("\n")).commit()
            }
        } catch (ignored: Throwable) {
            // Nothing left to do: the note is a courtesy.
        }
    }

    /** [note] for code that has no Context of its own (coroutines, threads). */
    fun noteGlobal(where: String, e: Throwable) {
        val c = app ?: return
        note(c, where, e)
    }

    /**
     * Called once the app has been up long enough to count as healthy, so a
     * normal run clears the startup-crash streak and the next start is a
     * normal one again.
     */
    fun noteHealthy(ctx: Context) {
        try {
            val s = sp(ctx)
            val bootAt = s.getLong(K_BOOT_AT, 0L)
            if (bootAt <= 0L) return
            if (System.currentTimeMillis() - bootAt < HEALTHY_AFTER_MS) return
            if (s.getInt(K_FAST, 0) == 0) return
            synchronized(lock) { s.edit().putInt(K_FAST, 0).commit() }
        } catch (ignored: Throwable) {
            // never a reason to fail
        }
    }

    class Crash(
        val stack: String,
        val at: Long,
        val thread: String,
        val where: String
    )

    fun lastCrash(ctx: Context): Crash? {
        val s = sp(ctx)
        val stack = s.getString(K_STACK, "").orEmpty()
        val at = s.getLong(K_AT, 0L)
        if (stack.isEmpty() || at <= 0L) return null
        return Crash(
            stack,
            at,
            s.getString(K_THREAD, "").orEmpty(),
            s.getString(K_WHERE, "").orEmpty()
        )
    }

    fun isUnseen(ctx: Context): Boolean {
        val s = sp(ctx)
        val at = s.getLong(K_AT, 0L)
        return at > 0L && at > s.getLong(K_SEEN, 0L)
    }

    fun markSeen(ctx: Context) {
        try {
            sp(ctx).edit().putLong(K_SEEN, System.currentTimeMillis()).commit()
        } catch (ignored: Throwable) {
            // nothing to do
        }
    }

    fun clear(ctx: Context) {
        try {
            synchronized(lock) {
                sp(ctx).edit()
                    .remove(K_STACK)
                    .remove(K_AT)
                    .remove(K_THREAD)
                    .remove(K_WHERE)
                    .remove(K_NOTES)
                    .remove(K_SEEN)
                    .commit()
            }
        } catch (ignored: Throwable) {
            // nothing to do
        }
    }

    // ------------------------------------------------------------- safe mode

    /** True when the last starts died at once and the WebViews are left out. */
    fun safeMode(ctx: Context): Boolean = try {
        sp(ctx).getBoolean(K_SAFE, false)
    } catch (e: Throwable) {
        false
    }

    fun setSafeMode(ctx: Context, on: Boolean) {
        try {
            synchronized(lock) {
                val e = sp(ctx).edit().putBoolean(K_SAFE, on)
                if (!on) e.putInt(K_FAST, 0)
                e.commit()
            }
        } catch (ignored: Throwable) {
            // nothing to do
        }
    }

    // ---------------------------------------------------------------- text

    /** The whole black box as the owner reads it in settings. */
    fun text(ctx: Context): String {
        val sb = StringBuilder()
        val crash = lastCrash(ctx)
        if (crash == null) {
            sb.append("아직 기록된 크래시가 없습니다.")
        } else {
            sb.append("마지막 크래시 · ").append(stamp(crash.at)).append('\n')
            if (crash.where.isNotEmpty()) sb.append(crash.where).append('\n')
            if (crash.thread.isNotEmpty()) sb.append("스레드: ").append(crash.thread).append('\n')
            sb.append('\n').append(crash.stack)
        }
        val notes = try {
            sp(ctx).getString(K_NOTES, "").orEmpty()
        } catch (e: Throwable) {
            ""
        }
        if (notes.isNotBlank()) {
            sb.append("\n\n— 넘어간 작은 오류 —\n").append(notes)
        }
        return sb.toString()
    }

    /** One line for a toast or the safe-mode screen: what actually broke. */
    fun headline(ctx: Context): String {
        val crash = lastCrash(ctx) ?: return "기록된 크래시가 없습니다."
        val first = crash.stack.lineSequence()
            .firstOrNull { it.isNotBlank() }
            ?.trim()
            .orEmpty()
        val whenText = stamp(crash.at)
        return if (first.isEmpty()) whenText else whenText + " · " + first.take(160)
    }

    private fun traceOf(e: Throwable): String {
        val sw = StringWriter()
        try {
            e.printStackTrace(PrintWriter(sw))
        } catch (ignored: Throwable) {
            return e.javaClass.name + ": " + (e.message ?: "")
        }
        val out = sw.toString()
        return if (out.length > MAX_STACK) out.take(MAX_STACK) + "\n…(이하 생략)" else out
    }

    private fun stamp(at: Long = System.currentTimeMillis()): String {
        val f = SimpleDateFormat("MM-dd HH:mm:ss", Locale.KOREA)
        return f.format(Date(at))
    }

    /** `4.0.3 (14)` — the build the crash belongs to. */
    private fun versionName(ctx: Context): String = try {
        val pm = ctx.packageManager
        val info = pm.getPackageInfo(ctx.packageName, 0)
        val name = info.versionName ?: "?"
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
        "$name ($code)"
    } catch (e: Throwable) {
        "?"
    }
}
