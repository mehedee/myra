package com.mehedee.myra.tv.data.receive

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.provider.Settings
import com.mehedee.myra.tv.data.MyraLibrary

/** The receiver of this TV together with its announcement on the home network. */
class ReceiverService(context: Context, library: MyraLibrary) {
  private val macs = PairedMacFile(context)
  private val network = context.getSystemService(NsdManager::class.java)
  private val name = {
    Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)?.takeIf { it.isNotBlank() } ?: Build.MODEL ?: "TV"
  }
  val receiver = TvReceiver(library, macs, macs.tvId, name)
  private var announced: NsdManager.RegistrationListener? = null
  private var announcedAddress: String? = null

  /** Listens, and tells the network where. Safe to call again after the network changed. */
  @Synchronized
  fun start() {
    val port = receiver.start()
    val address = receiver.state.value.address
    if (announced != null && address == announcedAddress) return
    withdraw()
    if (port == null || network == null) return
    val info = NsdServiceInfo().apply {
      serviceName = this@ReceiverService.name()
      serviceType = TvReceiver.SERVICE
      setPort(port)
      setAttribute("id", macs.tvId)
      setAttribute("v", "1")
    }
    val listener = Registration()
    // Without an announcement the Mac can still use the address shown in Settings.
    runCatching { network.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }.onSuccess {
      announced = listener
      announcedAddress = address
    }
  }

  @Synchronized
  fun stop() {
    withdraw()
    receiver.stop()
  }

  private fun withdraw() {
    announced?.let { runCatching { network?.unregisterService(it) } }
    announced = null
  }

  private class Registration : NsdManager.RegistrationListener {
    override fun onServiceRegistered(info: NsdServiceInfo) = Unit
    override fun onRegistrationFailed(info: NsdServiceInfo, error: Int) = Unit
    override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
    override fun onUnregistrationFailed(info: NsdServiceInfo, error: Int) = Unit
  }
}
