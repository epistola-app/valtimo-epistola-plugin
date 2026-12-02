// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2
package com.ritense.valtimo.epistola.training

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.core.io.ClassPathResource
import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The training case type is what the website's GZAC course (exercises `gzac-02` to `gzac-05`) and
 * the trainer's demos are written against (website `docs/training-epistola-users.md`, "The GZAC
 * training environment"). These are the parts the lessons name; change one and a lesson breaks.
 */
class TrainingCaseTypeTest {
    private val mapper = ObjectMapper()
    private val base = "config/case/training-omgevingsvergunning/1.0.0"

    @Test
    fun `the training facility clones the training case type`() {
        assertThat(TrainingProperties().templateCaseDefinitionKey).isEqualTo("training-omgevingsvergunning")
    }

    @Test
    fun `its case fields are the letter's data contract, with besluit as free text`() {
        val properties = json("document/definition/training-omgevingsvergunning.schema.document-definition.json").path("properties")
        assertThat(
            properties
                .path("aanvrager")
                .path("properties")
                .fieldNames()
                .asSequence()
                .toList(),
        ).containsExactly("naam", "adres")
        assertThat(properties.path("besluitdatum").path("format").asText()).isEqualTo("date")
        // Lesson 5 enters `misschien`: only the letter's data contract may refuse it, not the case.
        assertThat(properties.path("besluit").path("type").asText()).isEqualTo("string")
        assertThat(properties.path("besluit").has("enum")).isFalse()
        assertThat(
            properties
                .path("voorwaarden")
                .path("items")
                .path("type")
                .asText(),
        ).isEqualTo("string")
    }

    @Test
    fun `Besluit versturen has no process link, the learner adds the generate action`() {
        val linked = json("process-link/training-omgevingsvergunning.process-link.json").map { it.path("activityId").asText() }
        assertThat(element("besluit-versturen").getAttribute("name")).isEqualTo("Besluit versturen")
        assertThat(linked).doesNotContain("besluit-versturen")
        assertThat(linked).contains("haal-brief-op", "brief-bekijken", "brief-controleren", "startEvent")
    }

    @Test
    fun `it waits for the letter and has a success and a failure route keyed on besluitbrief`() {
        val wait = element("wacht-op-brief")
        assertThat(wait.localName).isEqualTo("intermediateCatchEvent")
        val conditions = elements("conditionExpression").map { it.textContent.trim() }
        assertThat(conditions).containsExactlyInAnyOrder(
            "\${besluitbrief.status == 'COMPLETED'}",
            "\${besluitbrief.status != 'COMPLETED'}",
        )
        assertThat(element("brief-controleren").getAttribute("name")).isEqualTo("Brief controleren")
        assertThat(element("brief-bekijken").getAttribute("name")).isEqualTo("Brief bekijken")
    }

    private fun json(path: String): JsonNode = ClassPathResource("$base/$path").inputStream.use { mapper.readTree(it) }

    private fun bpmnElements(): List<Element> {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val document =
            ClassPathResource(
                "$base/bpmn/training-omgevingsvergunning.bpmn",
            ).inputStream.use { factory.newDocumentBuilder().parse(it) }
        val all = document.getElementsByTagNameNS("*", "*")
        return (0 until all.length).map { all.item(it) as Element }
    }

    private fun element(id: String): Element = bpmnElements().first { it.getAttribute("id") == id }

    private fun elements(localName: String): List<Element> = bpmnElements().filter { it.localName == localName }
}