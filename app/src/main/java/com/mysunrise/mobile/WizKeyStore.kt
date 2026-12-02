package com.mysunrise.mobile

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Local integrations key imported through Android's file picker, encrypted in app-private storage. */
internal class WizKeyStore(private val context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "wiz_home_key_v1.enc"))

    fun hasKey(): Boolean = file.baseFile.isFile

    @Synchronized
    fun importHomeFile(uri: Uri) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            try {
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= 1_048_576)
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } finally { buffer.fill(0) }
        } ?: error("WiZ 파일을 열 수 없어요.")
        val raw = try { parseWizHomeKey(String(bytes, Charsets.UTF_8)) } finally { bytes.fill(0) }
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, masterKey(create = true))
            val payload = cipher.iv + cipher.doFinal(raw)
            val pending = file.startWrite()
            try {
                pending.write(payload)
                file.finishWrite(pending)
            } catch (failure: Exception) {
                file.failWrite(pending)
                throw failure
            } finally { payload.fill(0) }
        } finally { raw.fill(0) }
    }

    fun sign(params: String): String {
        val encrypted = file.readFully()
        val raw = try {
            require(encrypted.size == 44)
            val decipher = Cipher.getInstance("AES/GCM/NoPadding")
            decipher.init(Cipher.DECRYPT_MODE, masterKey(create = false), GCMParameterSpec(128, encrypted, 0, 12))
            decipher.doFinal(encrypted, 12, encrypted.size - 12)
        } finally { encrypted.fill(0) }
        return try {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(raw, "HmacSHA256"))
            Base64.encodeToString(mac.doFinal(params.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        } finally { raw.fill(0) }
    }

    private fun masterKey(create: Boolean): SecretKey {
        val alias = "miru_wiz_home_v1"
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keys.getKey(alias, null) as? SecretKey)?.let { return it }
        check(create)
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return generator.generateKey()
    }
}

internal fun parseWizHomeKey(json: String): ByteArray {
    val parser = JSONTokener(json)
    val root = parser.nextValue()
    require(parser.nextClean() == '\u0000')
    val candidates = mutableSetOf<String>()
    fun collect(node: Any?, depth: Int) {
        require(depth <= 16)
        when (node) {
            is JSONObject -> for (name in node.keys()) {
                if (name == "udp_signing_key") candidates.add(node.getString(name).lowercase())
                else collect(node.opt(name), depth + 1)
            }
            is JSONArray -> for (index in 0 until node.length()) collect(node.opt(index), depth + 1)
        }
    }
    collect(root, 0)
    val key = candidates.single()
    require(Regex("[0-9a-f]{32}").matches(key))
    return ByteArray(16) { index -> key.substring(index * 2, index * 2 + 2).toInt(16).toByte() }
}
