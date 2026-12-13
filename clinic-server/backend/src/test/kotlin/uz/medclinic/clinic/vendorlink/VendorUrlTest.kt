package uz.medclinic.clinic.vendorlink

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import uz.medclinic.clinic.vendorlink.domain.VendorUrl
import java.net.URI

class VendorUrlTest {
    private fun allowed(url: String, allowInsecure: Boolean = false) = VendorUrl.isAllowed(URI(url), allowInsecure)

    @Test
    fun `https always, plain http only to this computer unless development allows it`() {
        assertThat(allowed("https://vendor.example.uz")).isTrue()
        assertThat(allowed("http://localhost:8080")).isTrue()
        assertThat(allowed("http://LOCALHOST:8080")).isTrue()
        assertThat(allowed("http://127.0.0.1:8080")).isTrue()
        assertThat(allowed("http://[::1]:8080")).isTrue()

        assertThat(allowed("http://192.168.1.10:8080")).isFalse()
        assertThat(allowed("http://vendor.example.uz")).isFalse()
        assertThat(allowed("http://127.0.0.1.evil.uz")).isFalse()
        assertThat(allowed("http://localhost.evil.uz")).isFalse()
        assertThat(allowed("ftp://localhost")).isFalse()
        assertThat(allowed("localhost:8080")).isFalse()
        assertThat(VendorUrl.isAllowed(null, true)).isFalse()

        assertThat(allowed("http://192.168.1.10:8080", allowInsecure = true)).isTrue()
    }
}
