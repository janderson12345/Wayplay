package com.jaylynnconsulting.videoplayer

import android.app.ActivityOptions
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.Header
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Template
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * "Navigate to ..." said in the car. Android Auto sends it to the navigation app opened last, which can be
 * this one, and this one gives no directions: the place is handed on to Google Maps.
 */
object Directions {
    const val MAPS = "com.google.android.apps.maps"

    /** Opens Maps with no place, for a request that names none we can read. */
    const val MAPS_ONLY = "geo:0,0"

    private const val LONGEST = 200
    private val POINT = Regex("""\s*(-?\d{1,3}(?:\.\d{1,15})?)\s*,\s*(-?\d{1,3}(?:\.\d{1,15})?)\s*""")
    private val LABELED = Regex("""([^()]*)\(.*\)\s*""")

    fun isRequest(intent: Intent): Boolean = intent.action == CarContext.ACTION_NAVIGATE

    /**
     * Google Maps' own address for the place asked for. It is built again rather than passed along, so
     * whatever sent the request can only choose the place.
     */
    fun mapsUri(request: String?): String {
        val place = place(request) ?: return MAPS_ONLY
        return "google.navigation:q=${URLEncoder.encode(place, "UTF-8").replace("+", "%20")}&mode=d"
    }

    /** The name asked for or, without one, the point. (A point beside a name may only mean "near here".) */
    private fun place(request: String?): String? {
        if (request == null || !request.startsWith("geo:", ignoreCase = true)) return null
        val rest = request.substring("geo:".length)
        val asked = rest.substringAfter('?', "").split('&')
            .firstOrNull { it.startsWith("q=") }?.let { decode(it.substring(2)) }
            ?.filterNot(Char::isISOControl)?.trim()
        if (!asked.isNullOrEmpty()) {
            val labeled = LABELED.matchEntire(asked)?.let { point(it.groupValues[1]) }
            return labeled ?: point(asked) ?: asked.take(LONGEST)
        }
        return point(rest.substringBefore('?').substringBefore(';'))
    }

    /** "41.5,-81.7", if that is what it is. 0,0 stands for "no point given". */
    private fun point(text: String): String? {
        val (latitude, longitude) = POINT.matchEntire(text)?.destructured ?: return null
        val north = latitude.toDouble()
        val east = longitude.toDouble()
        if (north !in -90.0..90.0 || east !in -180.0..180.0 || (north == 0.0 && east == 0.0)) return null
        return "$latitude,$longitude"
    }

    private fun decode(text: String): String? =
        try {
            URLDecoder.decode(text, "UTF-8")
        } catch (_: IllegalArgumentException) {
            null
        }
}

/**
 * Opens Google Maps and says so. Android can refuse without an error when an app in the background opens
 * another, so the message always says what to do then. It goes away once something else is on the screen.
 */
class DirectionsScreen(carContext: CarContext, private val maps: String) : Screen(carContext) {
    private val handler = Handler(Looper.getMainLooper())
    private var asked = false

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                if (asked) return
                asked = true
                openMaps()
            }

            override fun onStop(owner: LifecycleOwner) {
                // (Not from inside the change itself: the screens below are being told about it too.)
                handler.post { finish() }
            }
        })
    }

    override fun onGetTemplate(): Template {
        val header = Header.Builder()
            .setTitle(carContext.getString(R.string.directions_title))
            .setStartHeaderAction(Action.BACK)
            .build()
        val back = Action.Builder()
            .setTitle(carContext.getString(R.string.directions_back))
            .setOnClickListener { finish() }
            .build()
        return MessageTemplate.Builder(carContext.getString(R.string.directions_message))
            .setHeader(header)
            .addAction(back)
            .build()
    }

    /** On the phone's own display, as the car library does for permissions; Android Auto shows it in the car. */
    private fun openMaps() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(maps))
            .setPackage(Directions.MAPS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY)
        // (Where to is never logged.)
        try {
            carContext.startActivity(intent, options.toBundle())
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "Google Maps isn't on this phone")
        } catch (e: SecurityException) {
            Log.w(TAG, "Android didn't let Google Maps open")
        }
    }

    private companion object {
        const val TAG = "WayplayDirections"
    }
}
