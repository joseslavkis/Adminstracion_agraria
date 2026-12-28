package com.joseslavkis.agro.mobile

import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.room.Room
import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.data.fields.RoomFieldRepository
import com.joseslavkis.agro.mobile.core.data.updates.ApkDownloader
import com.joseslavkis.agro.mobile.core.data.updates.SharedPreferencesUpdateCheckStore
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.updates.InstalledApp
import com.joseslavkis.agro.mobile.updates.InstalledVersion
import com.joseslavkis.agro.mobile.updates.UpdateDependencies
import com.joseslavkis.agro.mobile.updates.UpdateInstallService
import com.joseslavkis.agro.mobile.updates.UpdateMonitor
import com.joseslavkis.agro.mobile.updates.UpdatesViewModel
import com.joseslavkis.agro.mobile.updates.createUpdateDependencies
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.security.MessageDigest

internal fun updateRepositoryFor(
    debuggable: Boolean,
    configured: String?,
): String? =
    if (debuggable) {
        null
    } else {
        configured?.trim()?.takeIf { it.isNotEmpty() }
    }

private fun configuredUpdateRepository(context: Context): String? =
    updateRepositoryFor(
        debuggable = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0,
        configured = context.getString(R.string.update_repository),
    )

class AgroApplication : Application() {
    val container: AgroContainer by lazy { AgroContainer(this) }
}

class AgroContainer(
    context: Context,
) {
    private val appContext = context.applicationContext

    private val database: AgroDatabase =
        Room
            .databaseBuilder(appContext, AgroDatabase::class.java, AgroDatabase.DATABASE_NAME)
            .build()

    val fieldRepository: FieldRepository = RoomFieldRepository(database)

    val updateDependencies: UpdateDependencies by lazy {
        createUpdateDependencies(
            repository = configuredUpdateRepository(appContext),
            installed = readInstalledVersion(appContext),
            downloader = ApkDownloader(File(appContext.cacheDir, DOWNLOAD_CACHE)),
            installer = UpdateInstallService(appContext),
        )
    }

    val updateMonitor: UpdateMonitor by lazy {
        UpdateMonitor(
            dependenciesProvider = { updateDependencies },
            storeProvider = { SharedPreferencesUpdateCheckStore(appContext) },
            checkDispatcher = Dispatchers.IO,
        )
    }

    private val updateScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun checkUpdatesOnOpen() {
        updateScope.launch { updateMonitor.check(automatic = true) }
    }

    fun createUpdatesViewModel(): UpdatesViewModel = UpdatesViewModel(updateDependencies, updateMonitor)
}

private fun readInstalledVersion(context: Context): InstalledVersion? {
    val packageManager = context.packageManager
    val info =
        try {
            packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
            )
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    val signer = info?.signingInfo?.apkContentsSigners?.singleOrNull()
    if (info == null || signer == null) return null
    val fingerprint =
        MessageDigest
            .getInstance("SHA-256")
            .digest(signer.toByteArray())
            .joinToString("") { "%02X".format(it) }
    return InstalledVersion(
        versionName = info.versionName.orEmpty(),
        app =
            InstalledApp(
                applicationId = context.packageName,
                versionCode = info.longVersionCode,
                sdk = Build.VERSION.SDK_INT,
                signingCertificateSha256 = fingerprint,
            ),
    )
}

private const val DOWNLOAD_CACHE = "updates"
