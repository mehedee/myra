package com.mehedee.myra.tv.data.receive

import java.net.Inet4Address
import java.net.NetworkInterface

/** The private IPv4 address of the Ethernet or Wi-Fi interface, or null without a LAN. */
internal fun lanAddress(): String? =
  NetworkInterface.getNetworkInterfaces()?.asSequence().orEmpty()
    .filter { (it.name.startsWith("eth") || it.name.startsWith("wlan")) && it.isUp && !it.isLoopback }
    .sortedBy { it.name }
    .flatMap { it.inetAddresses.asSequence() }
    .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
    ?.hostAddress
