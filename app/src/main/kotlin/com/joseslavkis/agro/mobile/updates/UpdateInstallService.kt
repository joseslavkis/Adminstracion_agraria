package com.joseslavkis.agro.mobile.updates

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.net.Uri
import android.provider.Settings
import com.joseslavkis.agro.mobile.core.data.updates.AndroidApkInspector
import com.joseslavkis.agro.mobile.core.domain.updates.DownloadedUpdate
import com.joseslavkis.agro.mobile.core.domain.updates.InstalledApp
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateArtifactVerifier
import com.joseslavkis.agro.mobile.core.domain.updates.UpdateVerificationResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.IOException
import java.io.OutputStream

enum class InstallFailure {
    PERMISSION_DENIED,
    USER_REJECTED,
    CONFLICT,
    INCOMPATIBLE_ANDROID,
    INVALID_PACKAGE,
    STORAGE,
    TIMED_OUT,
    BLOCKED,
    UNKNOWN,
}

sealed interface InstallState {
    data object Idle : InstallState

    data object PermissionRequired : InstallState

    data object Verifying : InstallState

    data object Preparing : InstallState

    data object Installing : InstallState

    data class ConfirmationRequired(
        val intent: Intent,
    ) : InstallState

    data object Installed : InstallState

    data class Failed(
        val reason: InstallFailure,
    ) : InstallState
}

internal fun installGate(
    canRequestInstalls: Boolean,
    fileValid: Boolean,
): InstallState? =
    when {
        !canRequestInstalls -> {
            InstallState.PermissionRequired
        }

        !fileValid -> {
            InstallState.Failed(InstallFailure.INVALID_PACKAGE)
        }

        else -> {
            null
        }
    }

internal fun installStateForStatus(
    status: Int,
    confirmation: Intent?,
): InstallState =
    when (status) {
        PackageInstaller.STATUS_PENDING_USER_ACTION -> {
            confirmation?.let(InstallState::ConfirmationRequired) ?: InstallState.Failed(InstallFailure.UNKNOWN)
        }

        PackageInstaller.STATUS_SUCCESS -> {
            InstallState.Installed
        }

        else -> {
            InstallState.Failed(installFailureForStatus(status))
        }
    }

internal fun installFailureForStatus(status: Int): InstallFailure =
    when (status) {
        PackageInstaller.STATUS_FAILURE_ABORTED -> {
            InstallFailure.USER_REJECTED
        }

        PackageInstaller.STATUS_FAILURE_BLOCKED -> {
            InstallFailure.BLOCKED
        }

        PackageInstaller.STATUS_FAILURE_CONFLICT -> {
            InstallFailure.CONFLICT
        }

        PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> {
            InstallFailure.INCOMPATIBLE_ANDROID
        }

        PackageInstaller.STATUS_FAILURE_INVALID -> {
            InstallFailure.INVALID_PACKAGE
        }

        PackageInstaller.STATUS_FAILURE_STORAGE -> {
            InstallFailure.STORAGE
        }

        PackageInstaller.STATUS_FAILURE_TIMEOUT -> {
            InstallFailure.TIMED_OUT
        }

        else -> {
            InstallFailure.UNKNOWN
        }
    }

interface UpdateInstaller {
    val state: StateFlow<InstallState>

    val canRequestPackageInstalls: Boolean

    fun permissionSettingsIntent(): Intent

    fun install(
        update: DownloadedUpdate,
        installed: InstalledApp,
    ): Boolean
}

class UpdateInstallService(
    context: Context,
    private val verifier: UpdateArtifactVerifier = UpdateArtifactVerifier(AndroidApkInspector(context)),
) : UpdateInstaller,
    AutoCloseable {
    private val appContext = context.applicationContext
    private val packageManager = appContext.packageManager
    private val _state = MutableStateFlow<InstallState>(InstallState.Idle)
    override val state: StateFlow<InstallState> = _state.asStateFlow()
    private var resultReceiver: BroadcastReceiver? = null

    override val canRequestPackageInstalls: Boolean
        get() = packageManager.canRequestPackageInstalls()

    override fun permissionSettingsIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
            .setData(Uri.parse("package:${appContext.packageName}"))

    override fun install(
        update: DownloadedUpdate,
        installed: InstalledApp,
    ): Boolean {
        val file = File(update.path)
        val gate = installGate(canRequestPackageInstalls, file.isFile && file.length() > 0)
        return if (gate != null) {
            _state.value = gate
            false
        } else {
            _state.value = InstallState.Verifying
            val rejected = verifier.verify(update.metadata, installed, update.path) is UpdateVerificationResult.Rejected
            if (rejected) {
                _state.value = InstallState.Failed(InstallFailure.INVALID_PACKAGE)
                false
            } else {
                _state.value = InstallState.Preparing
                startSession(file)
            }
        }
    }

    private fun startSession(file: File): Boolean {
        val (sessionId, failure) = createSessionFor(file.length())
        if (sessionId == null) return fail(failure ?: InstallFailure.UNKNOWN)
        val submitted = writeAndCommit(file, sessionId)
        if (submitted) _state.value = InstallState.Installing
        return submitted
    }

    private fun createSessionFor(size: Long): Pair<Int?, InstallFailure?> =
        try {
            val parameters =
                PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
                    setSize(size)
                }
            packageManager.packageInstaller.createSession(parameters) to null
        } catch (_: IOException) {
            null to InstallFailure.STORAGE
        } catch (_: SecurityException) {
            null to InstallFailure.PERMISSION_DENIED
        }

    private fun writeAndCommit(
        file: File,
        sessionId: Int,
    ): Boolean =
        try {
            packageManager.packageInstaller.openSession(sessionId).use { session ->
                session.openWrite(APK_NAME, 0, file.length()).use { output ->
                    copyApk(file, output)
                    session.fsync(output)
                }
                registerResultReceiver()
                val pendingIntent =
                    PendingIntent.getBroadcast(
                        appContext,
                        sessionId,
                        Intent(ACTION_INSTALL_RESULT).setPackage(appContext.packageName),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                    )
                session.commit(pendingIntent.intentSender)
            }
            true
        } catch (_: IOException) {
            abandon(sessionId)
            fail(InstallFailure.STORAGE)
        } catch (_: SecurityException) {
            abandon(sessionId)
            fail(InstallFailure.PERMISSION_DENIED)
        }

    override fun close() {
        unregisterResultReceiver()
    }

    private fun registerResultReceiver() {
        if (resultReceiver != null) return
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(
                    context: Context?,
                    intent: Intent?,
                ) {
                    if (intent?.action != ACTION_INSTALL_RESULT) return
                    val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                    val confirmation = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                    val next = installStateForStatus(status, confirmation)
                    _state.value = next
                    if (next !is InstallState.ConfirmationRequired) unregisterResultReceiver()
                }
            }
        resultReceiver = receiver
        appContext.registerReceiver(receiver, IntentFilter(ACTION_INSTALL_RESULT), Context.RECEIVER_NOT_EXPORTED)
    }

    private fun unregisterResultReceiver() {
        val receiver = resultReceiver ?: return
        resultReceiver = null
        try {
            appContext.unregisterReceiver(receiver)
        } catch (_: IllegalArgumentException) {
            // The terminal broadcast may already have unregistered this receiver.
        }
    }

    private fun abandon(sessionId: Int) {
        unregisterResultReceiver()
        try {
            packageManager.packageInstaller.abandonSession(sessionId)
        } catch (_: SecurityException) {
            // An already finalized session cannot be abandoned.
        }
    }

    private fun fail(reason: InstallFailure): Boolean {
        unregisterResultReceiver()
        _state.value = InstallState.Failed(reason)
        return false
    }
}

private fun copyApk(
    file: File,
    output: OutputStream,
) {
    file.inputStream().use { input -> input.copyTo(output) }
}

private const val APK_NAME = "update.apk"
private const val ACTION_INSTALL_RESULT = "com.joseslavkis.agro.mobile.action.INSTALL_RESULT"
