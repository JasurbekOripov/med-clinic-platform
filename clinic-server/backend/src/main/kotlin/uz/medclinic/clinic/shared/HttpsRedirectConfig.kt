package uz.medclinic.clinic.shared

import org.apache.catalina.connector.Connector
import org.apache.tomcat.util.descriptor.web.SecurityCollection
import org.apache.tomcat.util.descriptor.web.SecurityConstraint
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory
import org.springframework.boot.web.server.WebServerFactoryCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * HTTPS on the clinic network (the installer's own certificate, see docs §22). [httpRedirectPort]: a plain http port
 * that only sends browsers to https, so the old address (http://192.168.1.10) keeps working. Null = no such port.
 */
@ConfigurationProperties("clinic.tls")
data class TlsProperties(val httpRedirectPort: Int? = null)

@Configuration(proxyBeanMethods = false)
class HttpsRedirectConfig {
    /**
     * A second Tomcat connector on [TlsProperties.httpRedirectPort]; every request on it is redirected to the https
     * port (Tomcat's CONFIDENTIAL constraint), so no page or API answers over plain http.
     */
    @Bean
    @ConditionalOnProperty("clinic.tls.http-redirect-port")
    fun httpToHttpsRedirect(tls: TlsProperties, @Value("\${server.port}") httpsPort: Int) =
        WebServerFactoryCustomizer<TomcatServletWebServerFactory> { factory ->
            val redirectPort = requireNotNull(tls.httpRedirectPort)
            require(redirectPort != httpsPort) { "clinic.tls.http-redirect-port must differ from server.port" }
            factory.addAdditionalConnectors(
                Connector(TomcatServletWebServerFactory.DEFAULT_PROTOCOL).apply {
                    scheme = "http"
                    secure = false
                    port = redirectPort
                    this.redirectPort = httpsPort
                },
            )
            factory.addContextCustomizers({ context ->
                context.addConstraint(
                    SecurityConstraint().apply {
                        userConstraint = "CONFIDENTIAL"
                        addCollection(SecurityCollection().apply { addPattern("/*") })
                    },
                )
            })
        }
}
