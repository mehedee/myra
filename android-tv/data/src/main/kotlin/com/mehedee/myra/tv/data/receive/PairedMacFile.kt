package com.mehedee.myra.tv.data.receive

import android.content.Context
import android.util.Base64
import java.util.UUID

/** Keys of paired Macs in the app's private preferences, which no backup includes. */
internal class PairedMacFile(context: Context) : PairedMacs {
  private val store = context.getSharedPreferences("paired-macs", Context.MODE_PRIVATE)

  /** Names this TV for good, so that a Mac knows it again at another address. */
  val tvId: String
    get() = store.getString(ID, null) ?: UUID.randomUUID().toString().also { store.edit().putString(ID, it).commit() }

  override fun key(id: String): ByteArray? = store.getString(KEY + id, null)?.let { Base64.decode(it, Base64.NO_WRAP) }

  override fun all(): List<PairedMac> = store.all.keys.filter { it.startsWith(NAME) }
    .map { PairedMac(it.removePrefix(NAME), store.getString(it, null).orEmpty()) }.sortedBy { it.name }

  override fun save(mac: PairedMac, key: ByteArray) {
    store.edit().putString(NAME + mac.id, mac.name).putString(KEY + mac.id, Base64.encodeToString(key, Base64.NO_WRAP)).commit()
  }

  override fun remove(id: String) {
    store.edit().remove(NAME + id).remove(KEY + id).commit()
  }

  private companion object {
    const val ID = "tv"
    const val KEY = "key:"
    const val NAME = "name:"
  }
}
