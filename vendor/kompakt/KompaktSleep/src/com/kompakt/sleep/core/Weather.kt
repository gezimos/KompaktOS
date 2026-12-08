package com.kompakt.sleep.core

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.SizeF
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.kompakt.sleep.R
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The weather for Kompakt AOD, as Katapult reads it: Mudita Weather's provider when that app is
 * installed, else the temperature in Google's At a Glance widget, hosted out of sight.
 */
object Weather {
    class Now(val temperature: Int, val unit: String, val conditionId: Int, val iconInfo: String?)

    // ------------------------------------------------------------ Mudita Weather

    private const val MUDITA = "com.mudita.weather"
    private val MUDITA_URI: Uri = Uri.parse("content://$MUDITA/widget_weather")

    fun muditaInstalled(c: Context): Boolean = try {
        c.packageManager.resolveContentProvider(MUDITA, 0) != null
    } catch (e: Exception) {
        false
    }

    private fun mudita(c: Context): Now? = try {
        c.contentResolver.query(MUDITA_URI, null, null, null, null)?.use { cur ->
            if (!cur.moveToFirst() || int(cur, "is_error") != 0) return@use null
            val temperature = int(cur, "temperature") ?: return@use null
            Now(temperature, str(cur, "measurement_unit").orEmpty(),
                int(cur, "weather_icon_id") ?: 0, str(cur, "weather_icon_info"))
        }
    } catch (e: Exception) {
        null
    }

    private fun int(cur: Cursor, name: String): Int? {
        val i = cur.getColumnIndex(name)
        return if (i < 0 || cur.isNull(i)) null else cur.getInt(i)
    }

    private fun str(cur: Cursor, name: String): String? {
        val i = cur.getColumnIndex(name)
        return if (i < 0 || cur.isNull(i)) null else cur.getString(i)
    }

    // ------------------------------------------------------------- At a Glance

    private const val GOOGLE = "com.google.android.googlequicksearchbox"
    private const val GLANCE_HINT = "SmartspaceWidgetProvider"
    private const val HOST_ID = 4712
    private const val KEY_WIDGET = "glance_widget_id"
    private const val HEIGHT_DP = 100
    private val TEMPERATURE = Regex("(-?\\d{1,3})\\s*°\\s*([CF](?![A-Za-z]))?")

    private var host: AppWidgetHost? = null
    /** One silent bind per process: an unbound widget is not asked for every minute. */
    private var bindTried = false
    private var view: AppWidgetHostView? = null
    /** The widget id [view] was made for: a new binding makes a new view. */
    private var viewId = -1

    private fun glance(c: Context): AppWidgetProviderInfo? = try {
        AppWidgetManager.getInstance(c).installedProviders.firstOrNull {
            it.provider.packageName == GOOGLE && it.provider.className.contains(GLANCE_HINT)
        }
    } catch (e: Exception) {
        null
    }

    private fun boundId(c: Context): Int {
        val info = glance(c) ?: return -1
        val id = Screens.prefs(c).getInt(KEY_WIDGET, -1)
        if (id == -1) return -1
        val bound = try {
            AppWidgetManager.getInstance(c).getAppWidgetInfo(id)?.provider
        } catch (e: Exception) {
            null
        }
        return if (bound == info.provider) id else -1
    }

    private fun host(c: Context) = host ?: AppWidgetHost(c.applicationContext, HOST_ID).also { host = it }

    /** Android's "allow this app to create widgets" dialog for At a Glance; null if not needed. */
    fun glanceBindIntent(c: Context): Intent? {
        val info = glance(c) ?: return null
        if (boundId(c) != -1) return null
        Screens.prefs(c).getInt(KEY_WIDGET, -1).takeIf { it != -1 }?.let {
            runCatching { host(c).deleteAppWidgetId(it) }
        }
        val id = try { host(c).allocateAppWidgetId() } catch (e: Exception) { return null }
        Screens.prefs(c).edit().putInt(KEY_WIDGET, id).apply()
        val bound = try {
            AppWidgetManager.getInstance(c).bindAppWidgetIdIfAllowed(id, info.provider)
        } catch (e: Exception) {
            false
        }
        if (bound) return null
        return Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
    }

    /** The widget's temperature; views are made on the main thread, so this waits for it. */
    private fun glanceNow(c: Context): Now? {
        // Unbound (the allow dialog never answered): the Kompakt app allows the binding, so it binds here.
        if (boundId(c) == -1 && !bindTried) {
            bindTried = true
            glanceBindIntent(c)
        }
        val id = boundId(c)
        if (id == -1) return null
        var result: Now? = null
        val done = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post {
            try {
                val app = c.applicationContext
                val v = view?.takeIf { viewId == id } ?: run {
                    val h = host(app)
                    h.startListening()
                    val info = AppWidgetManager.getInstance(app).getAppWidgetInfo(id)
                    h.createView(app, id, info).also { created ->
                        val m = app.resources.displayMetrics
                        created.updateAppWidgetSize(Bundle(),
                            listOf(SizeF(m.widthPixels / m.density, HEIGHT_DP.toFloat())))
                        view = created
                        viewId = id
                    }
                }
                result = parse(v)
            } catch (e: Exception) {
            } finally {
                done.countDown()
            }
        }
        done.await(3, TimeUnit.SECONDS)
        return result
    }

    private fun parse(v: AppWidgetHostView): Now? {
        val m = v.context.resources.displayMetrics
        v.measure(View.MeasureSpec.makeMeasureSpec(m.widthPixels, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((HEIGHT_DP * m.density).toInt(), View.MeasureSpec.AT_MOST))
        v.layout(0, 0, v.measuredWidth, v.measuredHeight)
        val texts = ArrayList<String>()
        collect(v, texts)
        val at = texts.indexOfLast { TEMPERATURE.containsMatchIn(it) }
        if (at < 0) return null
        val match = TEMPERATURE.find(texts[at]) ?: return null
        if (!logged) {
            logged = true
            Log.i("KompaktSleep", "At a Glance says: " + texts.joinToString(" | "))
        }
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        // The sky's words sit beside the temperature; a calendar title elsewhere must not count.
        return Now(match.groupValues[1].toInt(), match.groupValues[2],
            condition(listOfNotNull(texts.getOrNull(at - 1), texts[at])),
            if (hour in 6..17) "d" else "n")
    }

    /** At a Glance names the sky in words (text or description): as an OpenWeather id, -1 if none. */
    private fun condition(texts: List<String>): Int {
        val all = texts.joinToString(" ").lowercase()
        fun has(vararg words: String) = words.any { it in all }
        return when {
            has("thunder", "storm") -> 200
            has("sleet", "freezing", "wintry", "rain and snow", "snow and rain") -> 611
            has("snow", "flurr") -> 600
            has("drizzle", "light rain", "light shower") -> 300
            has("rain", "shower") -> 500
            has("fog", "mist", "haze", "smoke", "dust") -> 741
            has("mostly cloudy", "overcast") -> 804
            has("partly", "mostly sunny", "mostly clear", "few clouds") -> 802
            has("cloud") -> 804
            has("clear", "sunny", "fair") -> 800
            else -> -1
        }
    }

    private var logged = false

    private fun collect(v: View, out: MutableList<String>) {
        if (v is TextView) v.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
        v.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
        if (v is ViewGroup) for (i in 0 until v.childCount) collect(v.getChildAt(i), out)
    }

    // ------------------------------------------------------------------ both

    /** Where the weather comes from now: shown on the Settings tab. */
    fun source(c: Context): String = when {
        muditaInstalled(c) -> "Mudita Weather"
        boundId(c) != -1 -> "At a Glance"
        glance(c) != null -> "Allow"
        else -> "None"
    }

    /** Off the main thread. Before the first unlock the weather apps are locked: the last reading stands in. */
    fun now(c: Context): Now? {
        val p = Screens.prefs(c)
        if (!Screens.unlocked(c)) {
            if (!p.contains(KEY_LAST_T)) return null
            return Now(p.getInt(KEY_LAST_T, 0), p.getString(KEY_LAST_UNIT, "").orEmpty(),
                p.getInt(KEY_LAST_ID, 0), p.getString(KEY_LAST_INFO, null))
        }
        val now = (if (muditaInstalled(c)) mudita(c) else glanceNow(c)) ?: return null
        p.edit().putInt(KEY_LAST_T, now.temperature).putString(KEY_LAST_UNIT, now.unit)
            .putInt(KEY_LAST_ID, now.conditionId).putString(KEY_LAST_INFO, now.iconInfo).apply()
        return now
    }

    private const val KEY_LAST_T = "weather_last_temperature"
    private const val KEY_LAST_UNIT = "weather_last_unit"
    private const val KEY_LAST_ID = "weather_last_condition"
    private const val KEY_LAST_INFO = "weather_last_icon_info"

    /** The icon for a condition: OpenWeather ids, as Mudita Weather gives them; 0 (none) without one. */
    fun icon(now: Now): Int {
        if (now.conditionId < 0) return 0
        val day = now.iconInfo == null || now.iconInfo.endsWith("d")
        return when (now.conditionId) {
            in 200..232 -> R.drawable.ic_weather_thunderstorm
            in 300..321 -> R.drawable.ic_weather_rainy_light
            511 -> R.drawable.ic_weather_mix
            in 500..531 -> R.drawable.ic_weather_rainy
            in 611..616 -> R.drawable.ic_weather_mix
            in 600..622 -> R.drawable.ic_weather_snowy
            in 701..781 -> R.drawable.ic_weather_foggy
            800, 801 -> if (day) R.drawable.ic_weather_clear_day else R.drawable.ic_weather_clear_night
            802, 803 -> if (day) R.drawable.ic_weather_partly_cloudy_day else R.drawable.ic_weather_partly_cloudy_night
            else -> R.drawable.ic_weather_cloudy
        }
    }
}
