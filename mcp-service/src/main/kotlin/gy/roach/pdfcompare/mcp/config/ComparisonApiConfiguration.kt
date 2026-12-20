package gy.roach.pdfcompare.mcp.config

import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.client.RestClient

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ComparisonApiProperties::class)
class ComparisonApiConfiguration {

    @Bean
    fun comparisonRestClient(properties: ComparisonApiProperties): RestClient =
        RestClient.builder().baseUrl(properties.baseUrl).build()
}

@ConfigurationProperties("comparison.api")
data class ComparisonApiProperties(
    val baseUrl: String = "http://localhost:8091",
)