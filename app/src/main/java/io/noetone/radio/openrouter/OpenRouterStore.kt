package io.noetone.radio.openrouter

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import io.noetone.radio.R
import io.noetone.radio.localizedContext
import io.noetone.radio.runtimeString
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class OpenRouterStore internal constructor(context: Context, private val api: OpenRouterApi) {
    constructor(context: Context) : this(context, OpenRouterApi(context))

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("openrouter-selection", Context.MODE_PRIVATE)
    private val secret = OpenRouterSecret(File(appContext.noBackupFilesDir, "openrouter-credential"), appContext)
    private val lock = Mutex()
    @Volatile private var selection = loadSelection()
    private var remainingLimit: String? = null
    private var keyVerified = false
    private val updates = MutableStateFlow(settings())
    val state = updates.asStateFlow()

    fun priceLabelFor(context: Context): String? =
        selection?.route?.price?.formatLabel(context)

    internal suspend fun catalog(): List<OpenRouterRoute> = api.catalog()

    internal suspend fun verifyKey(newKey: String) = lock.withLock {
        val candidate = newKey.trim().takeIf(String::isNotEmpty)
        require(candidate == null || candidate.length in 12..500 && candidate.all { it in '!'..'~' }) {
            appContext.runtimeString(R.string.openrouter_invalid_api_key)
        }
        val key = candidate ?: withContext(Dispatchers.IO) { secret.read() }
        val checked = api.keyStatus(key)
        if (candidate != null) withContext(Dispatchers.IO) { secret.save(candidate) }
        remainingLimit = checked.remaining?.toPlainString()
        keyVerified = true
        publish()
    }

    internal suspend fun removeKey() = lock.withLock {
        withContext(Dispatchers.IO) { secret.delete() }
        remainingLimit = null
        keyVerified = false
        publish()
    }

    internal suspend fun select(route: OpenRouterRoute, narrator: String, host: String) = lock.withLock {
        require(narrator in route.voices && host in route.voices) { appContext.runtimeString(R.string.openrouter_choose_both_voices) }
        val selected = OpenRouterSelection(route, narrator, host)
        val saved = withContext(Dispatchers.IO) {
            prefs.edit()
                .putString("model", route.modelId)
                .putString("model-name", route.modelName)
                .putString("provider", route.provider)
                .putString("provider-name", route.providerName)
                .putString("format", route.format)
                .putString("min-speed", route.minSpeed?.toString())
                .putString("max-speed", route.maxSpeed?.toString())
                .putString("input-price", route.price?.input?.toPlainString())
                .putString("output-price", route.price?.output?.toPlainString())
                .putString("narrator", narrator)
                .putString("host", host)
                .commit()
        }
        if (!saved) throw IOException(appContext.runtimeString(R.string.openrouter_voices_save_failed))
        selection = selected
        publish()
    }

    suspend fun authorization(expectedRecipeKey: String? = null): OpenRouterAuthorization = lock.withLock {
        val selected = selection ?: throw IOException(appContext.runtimeString(R.string.openrouter_choose_model_and_voices))
        val key = withContext(Dispatchers.IO) { secret.read() }
        val authorization = OpenRouterAuthorization(key, selected)
        if (expectedRecipeKey != null && authorization.recipeKey != expectedRecipeKey) {
            throw IOException(appContext.runtimeString(R.string.openrouter_configuration_changed))
        }
        val checked = api.keyStatus(key)
        remainingLimit = checked.remaining?.toPlainString()
        keyVerified = true
        publish()
        if (checked.remaining?.signum()?.let { it <= 0 } == true) {
            throw IOException(appContext.runtimeString(R.string.openrouter_spending_limit_reached))
        }
        authorization
    }

    private fun loadSelection(): OpenRouterSelection? {
        val modelId = prefs.getString("model", null) ?: return null
        val provider = prefs.getString("provider", null) ?: return null
        val format = prefs.getString("format", null)?.takeIf { it == "mp3" || it == "wav" } ?: return null
        val narrator = prefs.getString("narrator", null) ?: return null
        val host = prefs.getString("host", null) ?: return null
        val input = prefs.getString("input-price", null)?.toBigDecimalOrNull()
        val output = prefs.getString("output-price", null)?.toBigDecimalOrNull()
        val route = OpenRouterRoute(
            modelId = modelId,
            modelName = prefs.getString("model-name", modelId) ?: modelId,
            provider = provider,
            providerName = prefs.getString("provider-name", provider) ?: provider,
            format = format,
            voices = listOf(narrator, host).distinct(),
            minSpeed = prefs.getString("min-speed", null)?.toDoubleOrNull(),
            maxSpeed = prefs.getString("max-speed", null)?.toDoubleOrNull(),
            price = if (input != null && output != null) OpenRouterPrice(input, output) else null,
        )
        return OpenRouterSelection(route, narrator, host)
    }

    private fun settings(): OpenRouterSettings {
        val selected = selection
        return OpenRouterSettings(
            hasKey = secret.exists(),
            modelId = selected?.route?.modelId,
            provider = selected?.route?.provider,
            narratorVoice = selected?.narratorVoice,
            hostVoice = selected?.hostVoice,
            remainingLimitUsd = remainingLimit,
            keyVerified = keyVerified,
            catalogPriceLabel = selected?.route?.price?.formatLabel(localizedContext(appContext)),
            recipeKey = selected?.recipeKey(),
        )
    }

    private fun publish() {
        updates.value = settings()
    }
}

private class OpenRouterSecret(file: File, private val context: Context) {
    private val credential = AtomicFile(file)
    private val store: KeyStore get() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun exists(): Boolean = credential.baseFile.isFile

    fun save(key: String) {
        try {
            val secretKey = (store.getKey(ALIAS, null) as? SecretKey) ?: newKey()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, secretKey) }
            val encrypted = cipher.doFinal(key.toByteArray(Charsets.UTF_8))
            val output = credential.startWrite()
            try {
                output.write(cipher.iv.size)
                output.write(cipher.iv)
                output.write(encrypted)
                credential.finishWrite(output)
            } catch (error: IOException) {
                credential.failWrite(output)
                throw error
            }
        } catch (_: GeneralSecurityException) {
            throw IOException(context.runtimeString(R.string.openrouter_key_protection_failed))
        }
    }

    fun read(): String {
        if (!exists()) throw IOException(context.runtimeString(R.string.openrouter_key_setup_required))
        try {
            val bytes = credential.readFully()
            val ivSize = bytes.firstOrNull()?.toInt() ?: 0
            if (ivSize !in 12..16 || bytes.size <= ivSize + 1) {
                throw IOException(context.runtimeString(R.string.openrouter_key_resave))
            }
            val key = store.getKey(ALIAS, null) as? SecretKey ?: throw IOException(context.runtimeString(R.string.openrouter_key_resave))
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 1, ivSize))
            return cipher.doFinal(bytes, ivSize + 1, bytes.size - ivSize - 1).toString(Charsets.UTF_8)
        } catch (_: GeneralSecurityException) {
            throw IOException(context.runtimeString(R.string.openrouter_key_unreadable))
        }
    }

    fun delete() {
        credential.delete()
        try {
            store.deleteEntry(ALIAS)
        } catch (_: GeneralSecurityException) {
            throw IOException(context.runtimeString(R.string.openrouter_key_removal_failed))
        }
    }

    private fun newKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    companion object {
        private const val ALIAS = "personal-radio-openrouter-v1"
    }
}
