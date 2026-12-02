// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.mindone.snapcase.ime.dict

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.mindone.snapcase.ime.StripLang

data class LanguagePackInfo(
    val code: String,
    val nativeName: String,
    val cyrillic: Boolean = false,
    val hangul: Boolean = false,
    val bundled: Boolean = false,
    val japanese: Boolean = false,
    val pinyin: Boolean = false,
    val traditional: Boolean = false,
)

class DictionaryPackManager(private val context: Context) {
    private val cache = ConcurrentHashMap<String, SnapDictBinary>()
    private val pinyinCache = ConcurrentHashMap<String, PinyinDict>()
    @Volatile private var jaCache: JapaneseDict? = null
    private val packDir: File = File(File(context.filesDir, "ime"), "dicts")

    fun installedCodes(): Set<String> {
        val result = LinkedHashSet<String>()
        CATALOG.filter { it.bundled }.forEach { result.add(it.code) }
        packDir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.endsWith(".snapdict")) {
                result.add(file.name.removeSuffix(".snapdict"))
            } else if (file.isFile && file.name.endsWith(".snapja")) {
                result.add(file.name.removeSuffix(".snapja"))
            } else if (file.isFile && file.name.endsWith(".snappy")) {
                result.add(file.name.removeSuffix(".snappy").replace('_', '-'))
            }
        }
        return result
    }

    fun isDownloaded(code: String): Boolean {
        val key = code.lowercase(Locale.ROOT)
        val pyKey = key.replace('-', '_')
        return File(packDir, "$key.snapdict").isFile ||
            File(packDir, "$key.snapja").isFile ||
            File(packDir, "$pyKey.snappy").isFile
    }

    fun get(code: String): SnapDictBinary? {
        val key = code.lowercase(Locale.ROOT)
        cache[key]?.let { return it }
        val userFile = File(packDir, "$key.snapdict")
        val loaded = if (userFile.isFile) {
            runCatching { userFile.inputStream().use(SnapDictBinary::load) }.getOrNull()
        } else {
            runCatching { context.assets.open("dict/$key.snapdict").use(SnapDictBinary::load) }.getOrNull()
        }
        if (loaded != null) cache[key] = loaded
        return loaded
    }

    fun getJapanese(): JapaneseDict? {
        jaCache?.let { return it }
        val userFile = File(packDir, "ja.snapja")
        val loaded = if (userFile.isFile) {
            runCatching { userFile.inputStream().use(JapaneseDict::load) }.getOrNull()
        } else {
            runCatching { context.assets.open("dict/ja.snapja").use(JapaneseDict::load) }.getOrNull()
        }
        if (loaded != null) jaCache = loaded
        return loaded
    }

    fun getPinyin(code: String): PinyinDict? {
        val key = code.lowercase(Locale.ROOT).replace('-', '_')
        pinyinCache[key]?.let { return it }
        val userFile = File(packDir, "$key.snappy")
        val loaded = if (userFile.isFile) {
            runCatching { userFile.inputStream().use(PinyinDict::load) }.getOrNull()
        } else {
            runCatching { context.assets.open("dict/$key.snappy").use(PinyinDict::load) }.getOrNull()
        }
        if (loaded != null) pinyinCache[key] = loaded
        return loaded
    }

    private fun httpGetText(urlString: String, expectedSha256: String, readTimeoutMs: Int = 25_000): String {
        val url = URL(urlString)
        require(url.protocol == "https" && url.host == "raw.githubusercontent.com" && (url.port == -1 || url.port == 443) && url.userInfo == null) {
            "Disallowed dictionary host: ${url.host}"
        }
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = readTimeoutMs
            requestMethod = "GET"
            instanceFollowRedirects = false
        }
        try {
            if (conn.responseCode !in 200..299) throw IllegalStateException("HTTP ${conn.responseCode}")
            val digest = MessageDigest.getInstance("SHA-256")
            val buf = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(16_384)
            var total = 0
            conn.inputStream.use { input ->
                while (true) {
                    val n = input.read(chunk)
                    if (n < 0) break
                    total += n
                    if (total > MAX_DOWNLOAD_BYTES) throw IllegalStateException("Dictionary download exceeded $MAX_DOWNLOAD_BYTES bytes")
                    digest.update(chunk, 0, n)
                    buf.write(chunk, 0, n)
                }
            }
            val actualSha256 = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actualSha256.equals(expectedSha256, ignoreCase = true)) {
                throw SecurityException("Dictionary SHA-256 mismatch for $urlString")
            }
            return buf.toString(Charsets.UTF_8.name())
        } finally {
            conn.disconnect()
        }
    }

    suspend fun downloadPack(pack: LanguagePackInfo): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            if (pack.japanese) {
                val combined = StringBuilder()
                for ((shard, sha) in MOZC_SHARD_SHA256.withIndex()) {
                    combined.append(
                        httpGetText(
                            "https://raw.githubusercontent.com/google/mozc/$MOZC_COMMIT/src/data/dictionary_oss/dictionary0$shard.txt",
                            sha,
                        ),
                    )
                    combined.append('\n')
                }
                val compiled = JapaneseDict.compileFromMozcTsv(combined.toString(), maxEntries = 30_000)
                val binary = JapaneseDict.fromBytes(compiled)
                packDir.mkdirs()
                val target = File(packDir, "ja.snapja")
                val tmp = File(packDir, "ja.tmp")
                tmp.writeBytes(compiled)
                if (!tmp.renameTo(target)) {
                    target.writeBytes(compiled)
                    tmp.delete()
                }
                jaCache = binary
                return@runCatching binary.count
            }
            if (pack.pinyin) {
                val pyKey = pack.code.lowercase(Locale.ROOT).replace('-', '_')
                val compiled = if (pack.traditional) {
                    val yaml = httpGetText(
                        "https://raw.githubusercontent.com/rime/rime-luna-pinyin/$RIME_LUNA_COMMIT/luna_pinyin.dict.yaml",
                        RIME_LUNA_SHA256,
                        35_000,
                    )
                    val essay = runCatching {
                        httpGetText(
                            "https://raw.githubusercontent.com/rime/rime-essay/$RIME_ESSAY_COMMIT/essay.txt",
                            RIME_ESSAY_SHA256,
                            25_000,
                        )
                    }.getOrNull()
                    PinyinDict.compileFromRimeYaml(yaml, essayText = essay, maxEntries = 30_000)
                } else {
                    val yaml = httpGetText(
                        "https://raw.githubusercontent.com/rime/rime-pinyin-simp/$RIME_SIMP_COMMIT/pinyin_simp.dict.yaml",
                        RIME_SIMP_SHA256,
                        35_000,
                    )
                    PinyinDict.compileFromRimeYaml(yaml, maxEntries = 30_000)
                }
                val binary = PinyinDict.fromBytes(compiled)
                packDir.mkdirs()
                val target = File(packDir, "$pyKey.snappy")
                val tmp = File(packDir, "$pyKey.tmp")
                tmp.writeBytes(compiled)
                if (!tmp.renameTo(target)) {
                    target.writeBytes(compiled)
                    tmp.delete()
                }
                pinyinCache[pyKey] = binary
                return@runCatching binary.count
            }
            val expectedSha = FREQUENCY_SHA256[pack.code.lowercase(Locale.ROOT)]
                ?: throw IllegalArgumentException("No pinned hash for dictionary ${pack.code}")
            val text = httpGetText(
                "https://raw.githubusercontent.com/hermitdave/FrequencyWords/$FREQUENCY_COMMIT/content/2018/${pack.code}/${pack.code}_50k.txt",
                expectedSha,
                20_000,
            )
            val compiled = SnapDictBinary.compileFromFrequencyText(
                text,
                maxWords = 25_000,
                cyrillic = pack.cyrillic,
                hangul = pack.hangul,
                locale = StripLang.localeForCode(pack.code),
            )
            val binary = SnapDictBinary.fromBytes(compiled)
            packDir.mkdirs()
            val target = File(packDir, "${pack.code.lowercase(Locale.ROOT)}.snapdict")
            val tmp = File(packDir, "${pack.code.lowercase(Locale.ROOT)}.tmp")
            tmp.writeBytes(compiled)
            if (!tmp.renameTo(target)) {
                target.writeBytes(compiled)
                tmp.delete()
            }
            cache[pack.code.lowercase(Locale.ROOT)] = binary
            binary.count
        }
    }

    fun removeDownloaded(code: String) {
        val key = code.lowercase(Locale.ROOT)
        val pyKey = key.replace('-', '_')
        File(packDir, "$key.snapdict").delete()
        File(packDir, "$key.snapja").delete()
        File(packDir, "$pyKey.snappy").delete()
        cache.remove(key)
        pinyinCache.remove(pyKey)
        if (key == "ja") jaCache = null
    }

    companion object {
        private const val MAX_DOWNLOAD_BYTES = 16 * 1024 * 1024
        private const val MOZC_COMMIT = "add20269d1d3ad433139364dd6f5444c0f3a6c92"
        private const val RIME_LUNA_COMMIT = "84685a7e7793e43278ca29368977b79d74d37a03"
        private const val RIME_ESSAY_COMMIT = "d95eeae056df429ecf993038c325a216f0b28c5b"
        private const val RIME_SIMP_COMMIT = "0c6861ef7420ee780270ca6d993d18d4101049d0"
        private const val FREQUENCY_COMMIT = "525f9b560de45753a5ea01069454e72e9aa541c6"
        private val MOZC_SHARD_SHA256 = listOf(
            "039b20a4b438ab7093b5ac4cef156dac0b14b1a9085eaa8e2f1fb22be7c25e69",
            "520eff6061e4c5e353c9be3e5c1a15045073cf9f0a923dddac49a9ad326c1271",
            "179724de6225d211ccaff4b9cffc77bb3c0efdb741b8048d732cc21f5732c2f1",
        )
        private const val RIME_LUNA_SHA256 = "a44e6061c776cdf5cd79be76613c7b3b6393c96d6897f4d03a6d247384a918b0"
        private const val RIME_ESSAY_SHA256 = "e7068093fad10a6d86b3a68f1067df474a01383b212bfa9836c6b99adac26ecb"
        private const val RIME_SIMP_SHA256 = "e341598343a0f0f2035bb1aafc34a7f3bb7887deeecb3f60796262aaa2983e6b"
        private val FREQUENCY_SHA256 = mapOf(
            "en" to "5351ff405b1126ef555791dd4d9798a48e3e9a501a9fc481a9da957752cfb458",
            "ru" to "6095f507cc167488ec66ada5a85ac50433503a08ad24a07c6eabdf54352c4e7f",
            "uk" to "881686fe66a168b79f6a9ee2f6cbbf944cfb12bfb7040913ef535cb29bd86ec9",
            "ko" to "8d00401b6728c8d6feeaa5455583c1a33408dd020aae4aa55609b25004d1d99d",
            "es" to "dcff3ad4316192f4dc4ff7d26e637c6ff314ef1ca0f3f720c5649018a71056c0",
            "de" to "d9e50546fd7e8b6fe6542a2b33c51d1331092b2a3916ec09f80d97856068705b",
            "fr" to "f81f7c570b6433764da99aa30f4dfb08d81c5926301377b709af23a13b1f9596",
            "it" to "bb96cdcb56d28342c1e909db6b2525448b7767136b7e86a2ccc649a1be66fc19",
            "pt" to "f97704382f97273ff59488b1885e7ac90d20f81fd92e5fbad3e3ce43633f495c",
            "pl" to "50bf8d30d1ed4f5cedceb3e40e74d793ec6bec0f16d9f3dd0a2c9e313402e10f",
            "nl" to "099bd0c27b514d54284360ad9ce2b4ef7b6903b22e848b67ab10f6aa2adb4baa",
            "tr" to "480192844e7fdfe9591bbf0b9cfbb96ed5751cfbba7024fd45d8cb7508e07d5c",
            "cs" to "1fb0576ef07cf5a543789d394cde1168573fc9e7adf427fd143249fd5547458d",
            "sv" to "566d0614a54f3c243bca4097c9bb824d46275abff31582157e73c166b7089500",
            "fi" to "8bc1d43dd54ea0c4432b1f6ae497759a332e984224819cf8a4f2337681c803b4",
            "ro" to "af4d7d1fc980ee7f988a5114dd34478dd5c7abd1e66a45c25a5da330f06faba5",
            "hu" to "b765780a1277c3b1e326205c972b1ea1631732ec54ab489d13d21618ceab4fec",
        )
        @Volatile private var instance: DictionaryPackManager? = null

        fun shared(context: Context): DictionaryPackManager =
            instance ?: synchronized(this) {
                instance ?: DictionaryPackManager(context.applicationContext).also { instance = it }
            }

        val CATALOG: List<LanguagePackInfo> = listOf(
            LanguagePackInfo("en", "English", bundled = true),
            LanguagePackInfo("ru", "Русский", cyrillic = true, bundled = true),
            LanguagePackInfo("uk", "Українська", cyrillic = true, bundled = true),
            LanguagePackInfo("ja", "日本語", bundled = true, japanese = true),
            LanguagePackInfo("ko", "한국어", hangul = true, bundled = true),
            LanguagePackInfo("zh-cn", "简体中文", bundled = true, pinyin = true),
            LanguagePackInfo("zh-tw", "繁體中文", bundled = true, pinyin = true, traditional = true),
            LanguagePackInfo("es", "Español"),
            LanguagePackInfo("de", "Deutsch"),
            LanguagePackInfo("fr", "Français"),
            LanguagePackInfo("it", "Italiano"),
            LanguagePackInfo("pt", "Português"),
            LanguagePackInfo("pl", "Polski"),
            LanguagePackInfo("nl", "Nederlands"),
            LanguagePackInfo("tr", "Türkçe"),
            LanguagePackInfo("cs", "Čeština"),
            LanguagePackInfo("sv", "Svenska"),
            LanguagePackInfo("fi", "Suomi"),
            LanguagePackInfo("ro", "Română"),
            LanguagePackInfo("hu", "Magyar"),
        )
    }
}
