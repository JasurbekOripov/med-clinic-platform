package uz.medclinic.clinic.shared

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory

class HttpsRedirectConfigTest {
    @Test
    fun `the extra http port only redirects to the https port`() {
        val factory = TomcatServletWebServerFactory(443)
        HttpsRedirectConfig().httpToHttpsRedirect(TlsProperties(httpRedirectPort = 80), 443).customize(factory)

        val connector = factory.additionalConnectors.single()
        assertThat(connector.port).isEqualTo(80)
        assertThat(connector.scheme).isEqualTo("http")
        assertThat(connector.secure).isFalse()
        assertThat(connector.redirectPort).isEqualTo(443)
        assertThat(factory.contextCustomizers).hasSize(1)
    }

    @Test
    fun `the redirect port cannot be the https port`() {
        val customizer = HttpsRedirectConfig().httpToHttpsRedirect(TlsProperties(httpRedirectPort = 443), 443)

        assertThatThrownBy { customizer.customize(TomcatServletWebServerFactory(443)) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }
}
