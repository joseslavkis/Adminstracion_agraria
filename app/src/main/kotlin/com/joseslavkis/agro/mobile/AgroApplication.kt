package com.joseslavkis.agro.mobile

import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.room.Room
import com.joseslavkis.agro.mobile.core.data.AgroDatabase
import com.joseslavkis.agro.mobile.core.data.fields.RoomFieldRepository
import com.joseslavkis.agro.mobile.core.data.fields.RoomSectorRepository
import com.joseslavkis.agro.mobile.core.data.livestock.RoomLivestockRepository
import com.joseslavkis.agro.mobile.core.data.rainfall.RoomRainfallRepository
import com.joseslavkis.agro.mobile.core.data.updates.ApkDownloader
import com.joseslavkis.agro.mobile.core.domain.fields.FieldRepository
import com.joseslavkis.agro.mobile.core.domain.fields.SectorRepository
import com.joseslavkis.agro.mobile.core.domain.livestock.LivestockRepository
import com.joseslavkis.agro.mobile.core.domain.rainfall.RainfallRepository
import com.joseslavkis.agro.mobile.core.domain.updates.InstalledApp
import com.joseslavkis.agro.mobile.notifications.AndroidNotificationPublisher
import com.joseslavkis.agro.mobile.notifications.ForegroundTracker
import com.joseslavkis.agro.mobile.notifications.NotificationPermissionManager
import com.joseslavkis.agro.mobile.updates.InstalledVersion
import com.joseslavkis.agro.mobile.updates.UpdateDependencies
import com.joseslavkis.agro.mobile.updates.UpdateInstallService
import com.joseslavkis.agro.mobile.updates.UpdateMonitor
import com.joseslavkis.agro.mobile.updates.UpdateRuntime
import com.joseslavkis.agro.mobile.updates.UpdatesViewModel
import com.joseslavkis.agro.mobile.updates.createUpdateDependencies
import com.joseslavkis.agro.mobile.updates.updateNotificationChannel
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

internal fun defaultUpdateDependencies(context: Context): UpdateDependencies =
    createUpdateDependencies(
        repository = configuredUpdateRepository(context),
        installed = readInstalledVersion(context),
        downloader = ApkDownloader(File(context.cacheDir, DOWNLOAD_CACHE)),
        installer = UpdateInstallService(context),
    )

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

class AgroApplication : Application() {
    val foregroundTracker: ForegroundTracker by lazy { ForegroundTracker(this) }
    internal val updateRuntime: UpdateRuntime by lazy { UpdateRuntime(this, foregroundTracker) }
    val container: AgroContainer by lazy { AgroContainer(this) }

    override fun onCreate() {
        super.onCreate()
        AndroidNotificationPublisher(this).createChannel(updateNotificationChannel(this))
    }
}

class AgroContainer internal constructor(
    context: Context,
    private val updates: UpdateRuntime,
) {
    constructor(context: Context) : this(context, (context.applicationContext as AgroApplication).updateRuntime)

    private val appContext = context.applicationContext
    private val database: AgroDatabase by lazy {
        Room
            .databaseBuilder(appContext, AgroDatabase::class.java, AgroDatabase.DATABASE_NAME)
            .addMigrations(
                AgroDatabase.MIGRATION_1_2,
                AgroDatabase.MIGRATION_2_3,
                AgroDatabase.MIGRATION_3_4,
                AgroDatabase.MIGRATION_4_5,
                AgroDatabase.MIGRATION_5_6,
                AgroDatabase.MIGRATION_6_7,
            ).build()
    }

    val fieldRepository: FieldRepository by lazy { RoomFieldRepository(database) }

    val sectorRepository: SectorRepository by lazy { RoomSectorRepository(database) }

    val livestockRepository: LivestockRepository by lazy { RoomLivestockRepository(database) }

    internal val rainfallRepository: RainfallRepository by lazy { RoomRainfallRepository(database) }

    val notificationPermissions: NotificationPermissionManager
        get() = updates.notificationPermissions

    val updateDependencies: UpdateDependencies
        get() = updates.updateDependencies

    val updateMonitor: UpdateMonitor
        get() = updates.updateMonitor

    internal val updateAlerts
        get() = updates.updateAlerts

    fun checkUpdatesOnOpen() = updates.checkUpdatesOnOpen()

    fun reconcileUpdateNotifications() = updates.reconcileUpdateNotifications()

    fun areUpdateNotificationsAvailable(): Boolean = updates.areUpdateNotificationsAvailable()

    fun createUpdatesViewModel(): UpdatesViewModel = updates.createUpdatesViewModel()
}
