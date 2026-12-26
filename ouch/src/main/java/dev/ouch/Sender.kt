package dev.ouch

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

internal data class Picked(
    /** The view's class and id, for whoever fixes it. Never shown to the person reporting. */
    val selector: String,
    val text: String?,
    /** In pixels from the window's top left, the same as the screenshot. */
    val rect: android.graphics.RectF? = null,
) {
    /** The words on it, short enough for the sheet. */
    val label: String? get() = text?.replace(Regex("\\s+"), " ")?.trim()?.ifEmpty { null }?.let { if (it.length > 40) it.take(38).trim() + "…" else it }
}

internal object Device {
    fun info(ctx: Context): JSONObject {
        val dm = ctx.resources.displayMetrics
        val tablet = (ctx.resources.configuration.screenLayout and Configuration.SCREENLAYOUT_SIZE_MASK) >= Configuration.SCREENLAYOUT_SIZE_LARGE
        return JSONObject().apply {
            put("platform", "android")
            put("os", "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            put("browser", "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}${if (tablet) ", tablet" else ""}")
            put("viewport", "${(dm.widthPixels / dm.density).toInt()} × ${(dm.heightPixels / dm.density).toInt()} dp")
            put("locale", Locale.getDefault().toLanguageTag())
            version(ctx)?.let { put("appVersion", it) }
            build(ctx)?.let { put("build", it) }
        }
    }
    fun version(ctx: Context): String? = Ouch.options.appVersion ?: runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull()
    @Suppress("DEPRECATION")
    fun build(ctx: Context): String? = Ouch.options.build ?: runCatching {
        val p = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) p.longVersionCode.toString() else p.versionCode.toString()
    }.getOrNull()
    fun appName(ctx: Context): String = runCatching { ctx.applicationInfo.loadLabel(ctx.packageManager).toString() }.getOrDefault("App")
    /** The screen's name as the person sees it, or null. Never a class name. */
    fun screenTitle(a: Activity): String? = Ouch.screenName ?: a.title?.toString()?.takeIf { it.isNotBlank() && it != appName(a) }
    fun screen(a: Activity?): String? = Ouch.screenName ?: a?.let { it.title?.toString()?.takeIf { t -> t.isNotBlank() && t != appName(it) } ?: it.javaClass.simpleName.removeSuffix("Activity") }
}

internal object Sender {
    private val io = Executors.newSingleThreadExecutor()

    /** Asks Ouch whether this project's plan shows the Ouch name. */
    fun readSettings() {
        val key = Ouch.key ?: return
        io.execute {
            runCatching {
                val c = URL(Ouch.options.host.trimEnd('/') + "/v1/config?key=" + key).openConnection() as HttpURLConnection
                c.connectTimeout = 15000; c.readTimeout = 15000
                val j = JSONObject(c.inputStream.bufferedReader().readText())
                if (j.has("badge")) Ouch.branded = j.getBoolean("badge")
            }
        }
    }

    fun announceBuild(app: Application) {
        val key = Ouch.key ?: return
        val v = Device.version(app) ?: return
        post("/v1/builds", JSONObject().put("key", key).put("platform", "android").put("version", v).put("build", Device.build(app) ?: "").put("sdk", "android").put("sdkVersion", Ouch.VERSION)) {}
    }

    fun payload(description: String, picked: Picked?, screenshot: ByteArray?, logs: List<LogLine>? = null): JSONObject? {
        val ctx = Ouch.app ?: return null
        val a = Ouch.current?.get()
        val screen = Device.screen(a)
        return JSONObject().apply {
            put("key", Ouch.key)
            put("description", description)
            put("page", JSONObject().apply {
                put("url", "app://${Device.appName(ctx)}/${screen ?: ""}")
                put("title", screen ?: Device.appName(ctx))
                picked?.let { put("selector", it.selector); it.text?.let { t -> put("selectorText", t.take(120)) } }
            })
            put("device", Device.info(ctx))
            put("console", JSONArray((logs ?: Capture.recentLogs()).map { JSONObject().put("level", it.level).put("message", it.message).put("at", it.at) }))
            put("network", JSONArray(Capture.network.all().takeLast(60).map { JSONObject().put("method", it.method).put("url", it.url).put("status", it.status).put("durationMs", it.durationMs).put("at", it.at) }))
            if (Ouch.reporter.isNotEmpty()) put("reporter", JSONObject(Ouch.reporter as Map<*, *>))
            Ouch.testCase?.let { put("testCaseRef", it) }
            screenshot?.let { put("screenshot", "data:image/jpeg;base64," + Base64.encodeToString(it, Base64.NO_WRAP)) }
        }
    }

    fun send(description: String, picked: Picked?, screenshot: ByteArray?, logs: List<LogLine>? = null, callback: (Result<Ouch.SentReport>) -> Unit) {
        io.execute {
            val body = payload(description, picked, screenshot, logs)
            if (body == null) { Ouch.main.post { callback(Result.failure(IllegalStateException("Ouch isn't started"))) }; return@execute }
            post("/v1/reports", body) { r ->
                val out = r.mapCatching { j ->
                    val ref = j.optString("ref").takeIf { it.isNotEmpty() } ?: error(j.optString("error", "Couldn't send the report"))
                    Ouch.SentReport(ref, j.optString("url").ifEmpty { null }, j.optString("title").ifEmpty { null })
                }
                Ouch.main.post { callback(out) }
            }
        }
    }

    fun post(path: String, body: JSONObject, done: (Result<JSONObject>) -> Unit) {
        io.execute {
            val r = runCatching {
                val c = URL(Ouch.options.host.trimEnd('/') + path).openConnection() as HttpURLConnection
                c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 15000; c.readTimeout = 60000
                c.setRequestProperty("content-type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
                val code = c.responseCode
                val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
                val j = runCatching { JSONObject(text) }.getOrDefault(JSONObject())
                if (code !in 200..299) error(j.optString("error", "Couldn't send the report ($code)"))
                j
            }
            done(r)
        }
    }
}
