// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.kumi

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.io.File
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.SecureRandom
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONObject

interface HostKeyProvider {
    fun identity(): HostIdentity?
    fun signChallenge(nonce: ByteArray): List<List<Int>>?
}

class AndroidHostKeyStore(
    private val storageFile: File,
    private val bridge: KumiBridge,
) : HostKeyProvider {
    private val lock = Any()
    @Volatile private var cachedIdentity: HostIdentity? = null

    private sealed interface DecryptResult {
        data class Ok(val seed: ByteArray) : DecryptResult
        data object Corrupt : DecryptResult
        data object TransientError : DecryptResult
    }

    override fun identity(): HostIdentity? = synchronized(lock) {
        cachedIdentity?.let { return it }
        if (!bridge.available) return null
        val seed = loadOrCreateSeedLocked() ?: return null
        try {
            val parsed = runCatching {
                val value = Replies.parse(bridge.ed25519PublicKey(seed)).value as? JSONObject ?: return null
                HostIdentity(
                    pubkey = value.getJSONArray("pubkey").ints(),
                    fingerprint = value.getString("fingerprint"),
                )
            }.getOrNull() ?: return null
            cachedIdentity = parsed
            parsed
        } finally {
            seed.fill(0)
        }
    }

    override fun signChallenge(nonce: ByteArray): List<List<Int>>? = synchronized(lock) {
        if (!bridge.available || nonce.size != NONCE_BYTES) return null
        val seed = loadOrCreateSeedLocked() ?: return null
        try {
            runCatching {
                val value = Replies.parse(bridge.ed25519SignChallenge(seed, nonce)).value as? JSONObject ?: return null
                val arr = value.getJSONArray("signature")
                if (arr.length() != 2) return null
                listOf(arr.getJSONArray(0).ints(), arr.getJSONArray(1).ints())
            }.getOrNull()
        } finally {
            seed.fill(0)
        }
    }

    private fun loadOrCreateSeedLocked(): ByteArray? {
        if (storageFile.isFile) {
            val blob = runCatching { storageFile.readBytes() }.getOrNull() ?: return null
            when (val decoded = decryptSeed(blob)) {
                is DecryptResult.Ok -> return decoded.seed
                DecryptResult.TransientError -> return null
                DecryptResult.Corrupt -> Unit
            }
        }
        val seed = ByteArray(SEED_BYTES)
        SecureRandom().nextBytes(seed)
        if (seed.all { it == 0.toByte() }) seed[0] = 1
        val encrypted = encryptSeed(seed, recreateOnKeyError = true) ?: run {
            seed.fill(0)
            return null
        }
        storageFile.parentFile?.mkdirs()
        val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
        val stored = runCatching {
            tmp.writeBytes(encrypted)
            tmp.setReadable(false, false)
            tmp.setReadable(true, true)
            tmp.setWritable(false, false)
            tmp.setWritable(true, true)
            if (!tmp.renameTo(storageFile)) {
                storageFile.writeBytes(encrypted)
                tmp.delete()
            }
            storageFile.setReadable(false, false)
            storageFile.setReadable(true, true)
            storageFile.setWritable(false, false)
            storageFile.setWritable(true, true)
            true
        }.getOrDefault(false)
        if (!stored) {
            seed.fill(0)
            return null
        }
        cachedIdentity = null
        return seed
    }

    private fun isPermanentKeyFailure(error: Throwable): Boolean =
        error is UnrecoverableKeyException ||
            error is KeyPermanentlyInvalidatedException ||
            error is InvalidKeyException ||
            error is AEADBadTagException

    private fun generateWrappingKey(ks: KeyStore): SecretKey {
        runCatching {
            if (ks.containsAlias(KEY_ALIAS)) ks.deleteEntry(KEY_ALIAS)
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun wrappingKey(forceRecreate: Boolean = false): SecretKey? = runCatching {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (forceRecreate) return@runCatching generateWrappingKey(ks)
        val existing = try {
            ks.getKey(KEY_ALIAS, null) as? SecretKey
        } catch (error: Throwable) {
            if (isPermanentKeyFailure(error)) null else throw error
        }
        existing ?: generateWrappingKey(ks)
    }.getOrNull()

    private fun encryptSeed(seed: ByteArray, recreateOnKeyError: Boolean): ByteArray? {
        fun tryEncrypt(key: SecretKey): ByteArray? {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            if (iv.size != GCM_IV_BYTES) return null
            val ciphertext = cipher.doFinal(seed)
            return ByteArray(1 + iv.size + ciphertext.size).apply {
                this[0] = FORMAT_VERSION
                System.arraycopy(iv, 0, this, 1, iv.size)
                System.arraycopy(ciphertext, 0, this, 1 + iv.size, ciphertext.size)
            }
        }
        val firstKey = wrappingKey(forceRecreate = false) ?: return null
        return try {
            tryEncrypt(firstKey)
        } catch (error: Throwable) {
            if (!recreateOnKeyError || !isPermanentKeyFailure(error)) return null
            val freshKey = wrappingKey(forceRecreate = true) ?: return null
            runCatching { tryEncrypt(freshKey) }.getOrNull()
        }
    }

    private fun decryptSeed(blob: ByteArray): DecryptResult {
        if (blob.size < 1 + GCM_IV_BYTES + SEED_BYTES + GCM_TAG_BYTES) return DecryptResult.Corrupt
        if (blob[0] != FORMAT_VERSION) return DecryptResult.Corrupt
        val key = try {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (!ks.containsAlias(KEY_ALIAS)) return DecryptResult.Corrupt
            (ks.getKey(KEY_ALIAS, null) as? SecretKey) ?: return DecryptResult.Corrupt
        } catch (error: Throwable) {
            return if (isPermanentKeyFailure(error)) DecryptResult.Corrupt else DecryptResult.TransientError
        }
        val iv = blob.copyOfRange(1, 1 + GCM_IV_BYTES)
        val ciphertext = blob.copyOfRange(1 + GCM_IV_BYTES, blob.size)
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            val seed = cipher.doFinal(ciphertext)
            if (seed.size == SEED_BYTES && !seed.all { it == 0.toByte() }) {
                DecryptResult.Ok(seed)
            } else {
                seed.fill(0)
                DecryptResult.Corrupt
            }
        } catch (error: Throwable) {
            if (isPermanentKeyFailure(error)) DecryptResult.Corrupt else DecryptResult.TransientError
        }
    }

    private fun JSONArray.ints(): List<Int> = (0 until length()).map(::getInt)

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "kumi_host_ed25519_wrap_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val FORMAT_VERSION: Byte = 1
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
        private const val GCM_TAG_BYTES = 16
        private const val SEED_BYTES = 32
        private const val NONCE_BYTES = 32
    }
}
