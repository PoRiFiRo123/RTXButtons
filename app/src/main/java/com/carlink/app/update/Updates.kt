package com.carlink.app.update

import android.content.Context
import android.util.Log
import com.carlink.app.BuildConfig
import com.carlink.app.ui.UiPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.MainScope
import java.io.File

/** The app's one [UpdateController], wired to Android (network, PackageManager, PackageInstaller). */
object Updates {
    /** MotoPlay's package; any other build never checks or installs. */
    const val RELEASE_PACKAGE = "com.nishit.motoplay"
    private const val TAG = "CarLink-Update"

    @Volatile private var instance: UpdateController? = null

    fun get(context: Context): UpdateController = instance ?: synchronized(this) {
        instance ?: create(context.applicationContext).also { instance = it }
    }

    /**
     * MotoPlay updates itself when it has one readable signer. An update must carry that same signer
     * ([create] pins it), so an APK from anyone else, or from a CI run that lost the key, is refused.
     */
    fun isSupported(context: Context): Boolean =
        context.packageName == RELEASE_PACKAGE && AndroidApkInspector.ownSigners(context).size == 1

    private fun create(app: Context): UpdateController {
        val current = AppVersion.parseVersionName(BuildConfig.VERSION_NAME) ?: AppVersion(0, 0, 0)
        val http = UrlConnectionHttp("MotoPlay/${BuildConfig.VERSION_NAME} (Android)")
        val supported = isSupported(app)
        val prefs = UiPreferences(app)
        Log.i(TAG, "updater: version $current, ${if (supported) "updates on" else "updates off (not the signed release build)"}")
        return UpdateController(
            scope = MainScope(),
            io = Dispatchers.IO,
            source = GitHubReleaseSource(http, current) { prefs.testVersions },
            http = http,
            verifier = UpdateVerifier(JavaSha256, AndroidApkInspector(app), app.packageName, BuildConfig.VERSION_CODE.toLong(),
                AndroidApkInspector.ownSigners(app).singleOrNull().orEmpty()),
            installer = PackageInstallerUpdater(app),
            prefs = prefs,
            current = current,
            supported = supported,
            downloadDir = File(app.cacheDir, "updates"),
            log = { Log.i(TAG, it) },
            awaitSessionQuiet = {
                val connection = com.carlink.core.connection.Connection.get(app)
                kotlinx.coroutines.flow.combine(connection.state, connection.pendingSwitch) { s, p -> UpdatePolicy.sessionQuiet(s, p) }
                    .first { quiet -> quiet.also { if (!it) Log.i(TAG, "update ready; installing once the session ends") } }
            },
        )
    }
}
