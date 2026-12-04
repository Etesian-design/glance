package com.bompotis.etesian.glance.cards

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri

/**
 * Glance built into the Etesian ROM: the weather place set in Etesian Settings (Events and notifications → Weather
 * location), followed as one card that moves with it. Read from the launcher through a signature permission, so a Glance
 * installed from elsewhere never sees it and keeps only its own places.
 */
object EtesianPlace {
    /** The follow's id for "the Etesian place" instead of coordinates. */
    const val ID = "etesian"
    private const val PERMISSION = "com.bompotis.etesian.launcher.permission.WEATHER_PLACE"
    private val URI: Uri = Uri.parse("content://com.bompotis.etesian.launcher.weather/place")

    /** Where and what it is, as last read: latitude, longitude, name, "region, country" (null: the phone's location). */
    data class Place(val lat: Double, val lon: Double, val name: String, val detail: String?)
    @Volatile var last: Place? = null
        private set

    /** True on the ROM: the launcher shares its place with this Glance. */
    fun available(ctx: Context) = ctx.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** Reads the place now (a quick local query); null off the ROM or before the phone has a place. */
    fun read(ctx: Context): Place? {
        if (!available(ctx)) return null
        val p = runCatching {
            ctx.contentResolver.query(URI, null, null, null, null)?.use { c ->
                if (!c.moveToFirst()) null
                else Place(c.getDouble(c.getColumnIndexOrThrow("lat")), c.getDouble(c.getColumnIndexOrThrow("lon")),
                    c.getString(c.getColumnIndexOrThrow("name")),
                    c.getString(c.getColumnIndexOrThrow("detail")).takeIf { c.getInt(c.getColumnIndexOrThrow("phone")) == 0 })
            }
        }.getOrNull()
        last = p
        return p
    }

    /** The follow for it, named by the place it is now. */
    fun follow(ctx: Context): Follow? = read(ctx)?.let { Follow(CardKind.WEATHER, ID, it.name + " · Etesian location") }
}
