package io.github.jpbaking.smsgateway.service

import io.github.jpbaking.smsgateway.net.AddressRanges
import io.github.jpbaking.smsgateway.net.CellularAddresses
import java.net.Inet4Address
import java.net.NetworkInterface

/** The phone's non-loopback IPv4 addresses, e.g. its Wi-Fi LAN address. */
fun localIpv4Addresses(): List<String> = runCatching {
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses.toList() }
        .filterIsInstance<Inet4Address>()
        .mapNotNull { it.hostAddress }
}.getOrDefault(emptyList())

/** The ones where the local network finds the phone. Nobody may connect over mobile data, so that address is left out. */
fun lanAddresses(cellular: CellularAddresses): List<String> =
    localIpv4Addresses().filterNot { ip -> AddressRanges.parse(ip)?.let(cellular::contains) == true }
