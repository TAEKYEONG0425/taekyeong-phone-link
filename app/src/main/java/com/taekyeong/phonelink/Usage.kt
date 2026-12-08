package com.taekyeong.phonelink

import android.content.Context
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What the owner's own key has spent, counted from the API's `usageMetadata`.
 *
 * Nothing here is billed or reported anywhere: the numbers are read from each
 * answer the phone itself received, kept in [Prefs] as today's and the running
 * total, and turned into an estimate with a small table of public per-million
 * prices. A free tier still shows the same token counts but really costs 0원,
 * which the card says in so many words.
 */
object Usage {

    /** USD per 1M tokens: (input, output), rounded public prices per family. */
    private val RATES: Map<String, Pair<Double, Double>> = mapOf(
        "gemini-4-neon" to (1.25 to 10.00),
        "gemini-4-hydrogen" to (1.25 to 10.00),
        "gemini-4-carbon" to (0.30 to 2.50),
        "gemini-3.5-flash-lite" to (0.10 to 0.40),
        "gemini-2.5-pro" to (1.25 to 10.00),
        "gemini-2.5-flash" to (0.30 to 2.50)
    )

    /** A name not in the table is priced like the middle of the 4 line. */
    private val DEFAULT_RATE = 1.25 to 10.00

    /** The card's own conversion rate; a note on the card says so. */
    const val KRW_PER_USD = 1_400.0

    private const val MICRO = 1_000_000.0

    /** Cached prompt tokens are charged at a quarter of the input price. */
    private const val CACHE_FACTOR = 0.25

    private val dayFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    /** The local calendar day the counters are kept for. */
    fun today(): String = dayFormat.format(Date())

    fun rate(model: String): Pair<Double, Double> =
        RATES[model.trim().lowercase()] ?: DEFAULT_RATE

    /**
     * Turns one answer's `usageMetadata` into tokens and an estimate, then adds
     * them to the counters. `promptTokenCount` includes cached tokens, which are
     * billed at a discount, so the price is computed from the fresh part and the
     * cached part separately. Output is the answer plus the thoughts that were
     * spent to make it, both billed as output.
     */
    fun record(ctx: Context, model: String, usage: JSONObject) {
        val prompt = usage.optInt("promptTokenCount", 0).coerceAtLeast(0)
        val cached = usage.optInt("cachedContentTokenCount", 0).coerceIn(0, prompt)
        val output = usage.optInt("candidatesTokenCount", 0).coerceAtLeast(0) +
            usage.optInt("thoughtsTokenCount", 0).coerceAtLeast(0)
        val (inRate, outRate) = rate(model)
        val fresh = prompt - cached
        val usd = (fresh * inRate + cached * inRate * CACHE_FACTOR + output * outRate) / MICRO
        val micro = Math.round(usd * MICRO)
        Prefs.addUsage(ctx, prompt.toLong(), output.toLong(), micro)
    }

    /** `$0.0123` — four decimals keep a single glance's cost visible. */
    fun usdText(micro: Long): String =
        String.format(Locale.US, "\$%.4f", micro / MICRO)

    /** `≈70원` — the estimate in the owner's own currency, rounded to a won. */
    fun krwText(micro: Long): String =
        String.format(Locale.KOREA, "%,d원", Math.round(micro / MICRO * KRW_PER_USD))

    /** `12,340` */
    fun tokensText(n: Long): String = String.format(Locale.KOREA, "%,d", n)
}
