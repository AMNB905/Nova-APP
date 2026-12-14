package com.am.music.data.update

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest

/**
 * 从 APK 里读出「这是谁、什么版本、谁签的」。
 *
 * 更新包和热修复补丁都走这里：更新包要求版本比当前新，补丁包的版本号则必须**等于**基线版本，
 * 两者只有判定规则不同，读取与签名比对是同一套。
 */
internal object ApkVerifier {

    data class Inspection(
        val packageName: String?,
        val versionCode: Long,
        /** 签名证书的 SHA-256（小写 hex）；没签名是 null。 */
        val signerSha256: String?,
    )

    /** 读不出可安装的包时返回 null。 */
    fun inspect(context: Context, file: File): Inspection? {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }
        val archive = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: return null
        val certs: List<ByteArray> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            archive.signingInfo?.apkContentsSigners?.map { it.toByteArray() } ?: emptyList()
        } else {
            @Suppress("DEPRECATION")
            archive.signatures?.map { it.toByteArray() } ?: emptyList()
        }
        val signer = certs.firstOrNull()?.let { cert ->
            MessageDigest.getInstance("SHA-256").digest(cert)
                .joinToString("") { byte -> "%02x".format(byte) }
        }
        return Inspection(archive.packageName, archive.longVersionCode, signer)
    }
}
