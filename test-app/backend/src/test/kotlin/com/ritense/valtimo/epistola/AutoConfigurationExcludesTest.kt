// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package com.ritense.valtimo.epistola

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.context.annotation.ImportCandidates
import org.springframework.core.io.ClassPathResource

/**
 * Every class the test app's configuration excludes from auto-configuration is one that Spring
 * Boot knows as such.
 *
 * Spring Boot ignores an excluded name it cannot find, without a word, so an exclude that outlives
 * a rename simply stops excluding. Boot 4 (Valtimo 13.58) moved Tomcat's metrics to
 * `org.springframework.boot.tomcat` and dropped RabbitMQ from this classpath, and the old names sat
 * here unnoticed until the demo's own copy of the list was checked. The `authentik` profile's
 * Keycloak excludes matter more: without them Valtimo's Keycloak client fails on the authentik
 * issuer.
 */
class AutoConfigurationExcludesTest {
    private val registered: Set<String> =
        ImportCandidates.load(AutoConfiguration::class.java, javaClass.classLoader).toSet()

    @ParameterizedTest
    @ValueSource(strings = ["config/application.yml", "config/application-authentik.yml"])
    fun `every excluded class is a registered auto-configuration`(file: String) {
        val excludes = excludesIn(file)

        assertThat(excludes).describedAs("excludes in %s", file).isNotEmpty
        assertThat(excludes)
            .describedAs("excludes in %s that Spring Boot does not register as auto-configuration", file)
            .allSatisfy { assertThat(registered).contains(it) }
    }

    private fun excludesIn(file: String): List<String> {
        val yaml = YamlPropertiesFactoryBean().apply { setResources(ClassPathResource(file)) }
        val properties = checkNotNull(yaml.getObject()) { "$file has no properties" }
        return properties
            .stringPropertyNames()
            .filter { it.startsWith("spring.autoconfigure.exclude") }
            .flatMap { properties.getProperty(it).split(',') }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }
}