package com.agelectronica.doctor4assistant.data.local.config

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.agelectronica.doctor4assistant.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

internal fun resolveNvidiaKey(panel: String?, embedded: String): String =
    panel?.trim()?.takeIf { it.isNotEmpty() } ?: embedded.trim()

@Singleton
class DeviceSecrets @Inject constructor(@ApplicationContext context: Context) {
    private val store = EncryptedSharedPreferences.create(
        context, "tero_secure", MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )
    val configured get() = store.contains("pin")

    fun setPin(value: String): Boolean = value.matches(Regex("[0-9]{6,12}")) &&
        store.edit().putString("pin", value).commit()

    fun verify(value: String): Boolean {
        val now = System.currentTimeMillis()
        if (now < store.getLong("until", 0)) return false
        val valid = configured && value == store.getString("pin", null)
        val count = if (valid) 0 else store.getInt("failures", 0) + 1
        store.edit().putInt("failures", count % 5)
            .putLong("until", if (count >= 5) now + 60_000 else 0).apply()
        return valid
    }

    val hasOverride get() = !store.getString("nim", null).isNullOrBlank()
    val hasEmbeddedKey get() = BuildConfig.NVIDIA_KEY.isNotBlank()
    fun apiKey() = resolveNvidiaKey(store.getString("nim", null), BuildConfig.NVIDIA_KEY)
    fun setApiKey(value: String): Boolean = value.matches(Regex("[A-Za-z0-9._-]{10,512}")) &&
        store.edit().putString("nim", value).commit()
}
