package com.mehedee.myra.tv.data.tmdb

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

interface TokenStore {
  /** Empty when no token is set or the stored one cannot be decrypted. */
  fun read(): String

  /** A blank value removes the token. */
  fun save(token: String)
}

/** The TMDB read token, encrypted with a Keystore key. Call off the main thread. */
class EncryptedTokenStore(context: Context) : TokenStore {
  private val context = context.applicationContext

  private val preferences: SharedPreferences by lazy {
    try {
      open()
    } catch (_: Exception) {
      // A lost Keystore key makes the file unreadable. It only holds the token, so start again.
      context.deleteSharedPreferences(FILE)
      open()
    }
  }

  private fun open(): SharedPreferences =
    EncryptedSharedPreferences.create(
      context,
      FILE,
      MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
      EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
      EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

  override fun read(): String = runCatching { preferences.getString(KEY, "").orEmpty() }.getOrDefault("")

  override fun save(token: String) {
    val cleaned = token.trim()
    val editor = preferences.edit()
    if (cleaned.isEmpty()) editor.remove(KEY) else editor.putString(KEY, cleaned)
    check(editor.commit()) { "Could not save the TMDB token." }
  }

  private companion object {
    const val FILE = "myra-tmdb"
    const val KEY = "read-token"
  }
}
