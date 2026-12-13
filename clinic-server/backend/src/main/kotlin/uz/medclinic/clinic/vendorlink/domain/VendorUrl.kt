package uz.medclinic.clinic.vendorlink.domain

import java.net.URI

/**
 * Which Vendor Platform addresses the clinic may talk to: https always; plain http only to this computer itself
 * (the vendor in Docker on the same server, bound to 127.0.0.1: nothing crosses the network) or when
 * [allowInsecure] is set (development). Names other than `localhost` are not resolved: DNS could point them anywhere.
 */
object VendorUrl {
    private val loopbackV4 = Regex("""127\.\d{1,3}\.\d{1,3}\.\d{1,3}""")

    fun isAllowed(uri: URI?, allowInsecure: Boolean): Boolean {
        val host = uri?.host ?: return false
        return when (uri.scheme?.lowercase()) {
            "https" -> true
            "http" -> allowInsecure || isLoopback(host)
            else -> false
        }
    }

    private fun isLoopback(host: String): Boolean =
        host.equals("localhost", ignoreCase = true) || host == "[::1]" || loopbackV4.matches(host)
}
