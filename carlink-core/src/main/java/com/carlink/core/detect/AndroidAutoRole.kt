package com.carlink.core.detect

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/**
 * Android Auto on this phone needs Android's car projection role on Android 13 and later. Phones that come
 * with Android Auto give it that; where it was only installed as an ordinary app it can't get it, and its
 * head unit server takes the connection and then dies or stays silent (open-headunit #1408, #1437).
 */
object AndroidAutoRole {
    private const val PACKAGE = "com.google.android.projection.gearhead"
    private const val PROFILE = "android.permission.REQUEST_COMPANION_PROFILE_AUTOMOTIVE_PROJECTION"
    private const val SELF_MANAGED = "android.permission.REQUEST_COMPANION_SELF_MANAGED"

    data class Grants(val profile: Boolean, val selfManaged: Boolean, val system: Boolean)

    fun read(context: Context): Grants? = runCatching {
        val pm = context.packageManager
        fun granted(permission: String) = pm.checkPermission(permission, PACKAGE) == PackageManager.PERMISSION_GRANTED
        val flags = pm.getApplicationInfo(PACKAGE, 0).flags
        Grants(granted(PROFILE), granted(SELF_MANAGED), flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0)
    }.getOrNull()

    /** Unreadable counts as fine: better a wrong hint less than a wrong "impossible". */
    fun missing(sdk: Int, grants: Grants?): Boolean = grants != null && sdk >= 33 && !(grants.profile && grants.selfManaged)

    fun missing(context: Context): Boolean = missing(Build.VERSION.SDK_INT, read(context))

    fun describe(context: Context): String = read(context)?.let {
        "car projection profile=${word(it.profile)} selfManaged=${word(it.selfManaged)} systemApp=${it.system}"
    } ?: "car projection permissions unreadable"

    private fun word(granted: Boolean) = if (granted) "GRANTED" else "DENIED"
}
