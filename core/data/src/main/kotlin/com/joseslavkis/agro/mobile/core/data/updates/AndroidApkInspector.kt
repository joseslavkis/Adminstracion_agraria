package com.joseslavkis.agro.mobile.core.data.updates

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import com.joseslavkis.agro.mobile.core.domain.updates.ApkInspection
import com.joseslavkis.agro.mobile.core.domain.updates.ApkInspector
import java.io.File
import java.io.IOException
import java.security.DigestInputStream
import java.security.MessageDigest

class AndroidApkInspector(
    context: Context,
) : ApkInspector {
    private val packageManager = context.applicationContext.packageManager

    override fun inspect(apkPath: String): ApkInspection? {
        val digest = fileDigest(File(apkPath)) ?: return null
        val archive = archiveFor(apkPath)
        return archive?.let { toInspection(it, digest) }
    }

    private fun archiveFor(apkPath: String): PackageInfo? =
        try {
            packageManager.getPackageArchiveInfo(
                apkPath,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
            )
        } catch (_: SecurityException) {
            null
        }

    private fun toInspection(
        archive: PackageInfo,
        digest: Pair<Long, String>,
    ): ApkInspection? {
        val application = archive.applicationInfo ?: return null
        // getPackageArchiveInfo collects certificates with signature verification when signing flags are requested.
        val signing = archive.signingInfo
        val signers = signing?.apkContentsSigners?.map { signerSha256(it.toByteArray()) }.orEmpty()
        return ApkInspection(
            applicationId = archive.packageName,
            versionCode = archive.longVersionCode,
            minSdk = application.minSdkVersion,
            debuggable = application.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0,
            sizeBytes = digest.first,
            sha256 = digest.second,
            signersSha256 = signers,
            certificateVerified = signers.isNotEmpty(),
        )
    }
}

private fun fileDigest(file: File): Pair<Long, String>? {
    val digest = MessageDigest.getInstance("SHA-256")
    val total =
        try {
            digestContent(file, digest)
        } catch (_: IOException) {
            return null
        }
    return total to hex(digest.digest())
}

private fun digestContent(
    file: File,
    digest: MessageDigest,
): Long {
    var total = 0L
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    DigestInputStream(file.inputStream(), digest).use { input ->
        var count = input.read(buffer)
        while (count != -1) {
            total += count
            count = input.read(buffer)
        }
    }
    return total
}

internal fun signerSha256(certificate: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256")
    return hex(digest.digest(certificate))
}

private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02X".format(it) }
