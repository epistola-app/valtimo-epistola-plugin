// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package com.ritense.valtimo.epistola

import app.epistola.valtimo.service.EpistolaApiException
import app.epistola.valtimo.service.EpistolaService
import com.ritense.valtimo.Application
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.catchThrowableOfType
import org.junit.jupiter.api.Test
import org.operaton.bpm.engine.RepositoryService
import org.operaton.bpm.engine.RuntimeService
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.testcontainers.containers.GenericContainer
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.containers.wait.strategy.Wait
import org.testcontainers.utility.DockerImageName
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * The whole application, with the real Epistola client, against the contract's mock server.
 *
 * <p>Every other test of the test-app mocks [EpistolaService], and the plugin's own mock-server
 * test builds the client outside any application. Neither runs the client the way an installation
 * does: inside Valtimo, on Valtimo's classpath, behind Valtimo's web layer and security. That is
 * where Valtimo 13.58 broke it twice without either test noticing — Spring's own Jackson 3
 * converter wrote unset fields as `null`, and Operaton 2's Scala module turned a problem's
 * details into Scala collections. The mock server (Prism) validates every request against the
 * contract and answers with the contract's examples, so a request the contract refuses fails here.
 *
 * <p>Also covered, because nothing else runs them in a real application:
 * - the admin endpoints, which call into Valtimo's own services (the usage overview broke that way
 *   in 1.0.5);
 * - a plugin configuration and process links saved through Valtimo's REST API, read back, and run
 *   — generate, `check-job-status` and download in one process.
 */
@SpringBootTest(classes = [Application::class])
@AutoConfigureMockMvc
@ActiveProfiles("test")
class EpistolaContractE2ETest {
    @Autowired
    lateinit var mockMvc: MockMvc

    @Autowired
    lateinit var objectMapper: ObjectMapper

    @Autowired
    lateinit var epistolaService: EpistolaService

    @Autowired
    lateinit var repositoryService: RepositoryService

    @Autowired
    lateinit var runtimeService: RuntimeService

    @Autowired
    lateinit var jdbcTemplate: JdbcTemplate

    // --- The client, as an installation runs it ---------------------------------------------------

    @Test
    fun `the configurators read catalogs, templates, variants and environments through the real client`() {
        val configurations = getJson("$PLUGIN/configurations")
        assertThat(configurations.values().map { it.path("id").asText("") }).contains(DEMO_CONFIGURATION_ID)

        val config = "$PLUGIN/configurations/$DEMO_CONFIGURATION_ID"
        val catalogs = getJson("$config/catalogs?anyEnvironment=true")
        assertThat(catalogs.isArray && !catalogs.isEmpty).describedAs("catalogs: %s", catalogs).isTrue()
        val catalogId = catalogs[0].path("id").asText("")
        assertThat(catalogId.split('/')).describedAs("a catalog is named registry/namespace/key").hasSize(3)

        val templates = getJson("$config/templates?catalogId=$catalogId&anyEnvironment=true")
        assertThat(templates.isArray && !templates.isEmpty).describedAs("templates: %s", templates).isTrue()
        val templateId = templates[0].path("id").asText("")

        val details = getJson("$config/templates/$templateId?catalogId=$catalogId&anyEnvironment=true")
        assertThat(details.path("id").asText("")).isEqualTo(templateId)

        val variants = getJson("$config/templates/$templateId/variants?catalogId=$catalogId&anyEnvironment=true")
        assertThat(variants.isArray && !variants.isEmpty).describedAs("variants: %s", variants).isTrue()

        val environments = getJson("$config/environments")
        assertThat(environments.isArray && !environments.isEmpty).describedAs("environments: %s", environments).isTrue()

        assertThat(getJson("$config/attributes?catalogId=$catalogId&anyEnvironment=true").isArray).isTrue()
        assertThat(getJson("$config/design-scope?catalogId=$catalogId&anyEnvironment=true").isObject).isTrue()
        val catalogTemplates = getJson("$config/catalog-templates?catalogId=$catalogId&anyEnvironment=true")
        assertThat(catalogTemplates.path("templates").isEmpty).describedAs("catalog templates: %s", catalogTemplates).isFalse()
    }

    @Test
    fun `a refusal's details arrive as plain Java collections, which the plugin can read`() {
        // An invalid tenant key: the mock server refuses it with a validation problem whose `errors`
        // is a list. Operaton 2's Scala module, registered by a client that registers every module
        // it finds, made that a Scala list.
        val refusal =
            catchThrowableOfType(EpistolaApiException::class.java) {
                epistolaService.getTemplates(mockServerUrl(), API_KEY, "X", "local/demo/municipality-demo")
            }

        assertThat(refusal).describedAs("Epistola's refusal, translated by the plugin").isNotNull()
        assertThat(refusal.httpStatus).isEqualTo(400)
        val errors = refusal.problemExtensions["errors"]
        assertThat(errors).isInstanceOf(java.util.List::class.java)
        assertThat((errors as List<*>).first()).isInstanceOf(java.util.Map::class.java)
    }

    // --- The admin page ----------------------------------------------------------------------------

    @Test
    fun `the health check reaches Epistola and reads its contract version`() {
        val health = getJson("$ADMIN/health")
        val demo = health.values().single { it.path("configurationId").asText("") == DEMO_CONFIGURATION_ID }

        assertThat(demo.path("reachable").asBoolean(false)).describedAs("health: %s", demo).isTrue()
        // From the ping, which sends a request body: the kind Spring's own converter wrote wrong.
        assertThat(demo.path("serverContractVersion").asText("")).isNotBlank()
    }

    @Test
    fun `the admin page's overview, versions, changelog and checks answer in the real application`() {
        val usage = getJson("$ADMIN/usage")
        assertThat(usage.values().map { it.path("processDefinitionKey").asText("") })
            .describedAs("the usage overview lists the demo's links")
            .contains("single-document")
        assertThat(
            usage
                .values()
                .first { it.path("processDefinitionKey").asText("") == "single-document" }
                .path("caseDefinitionKey")
                .asText(""),
        ).describedAs("read from Valtimo's case definition, which broke the overview in 1.0.5")
            .isEqualTo("example")

        assertThat(getJson("$ADMIN/versions").path("pluginVersion").isMissingNode).isFalse()
        assertThat(getJson("$ADMIN/changelog").isArray).isTrue()
        assertThat(getJson("$ADMIN/pending").isArray).isTrue()
        assertThat(getJson("$ADMIN/validations").isObject).isTrue()

        val linkId =
            usage
                .values()
                .first()
                .path("processLinkId")
                .asText("")
        assertThat(getJson("$ADMIN/export/$linkId").isObject).isTrue()
    }

    @Test
    fun `a bundled catalog is redeployed to Epistola from the admin page`() {
        val catalogs = getJson("$ADMIN/configurations/$DEMO_CONFIGURATION_ID/catalogs")
        assertThat(catalogs.isArray && !catalogs.isEmpty).describedAs("bundled catalogs: %s", catalogs).isTrue()
        val slug = catalogs[0].path("slug").asText("")

        val result = postJson("$ADMIN/configurations/$DEMO_CONFIGURATION_ID/catalogs/$slug/redeploy", "")

        assertThat(result.path("success").asBoolean(false)).describedAs("redeploy: %s", result).isTrue()
    }

    // --- Saved through Valtimo's API, read back, and run --------------------------------------------

    @Test
    fun `a configuration and links saved through Valtimo's API generate, check and download a letter`() {
        // A configuration of its own, so what is read back is what this request stored.
        val created =
            postJson(
                "/api/v1/plugin/configuration",
                """
                {
                  "definitionKey": "epistola",
                  "title": "Contract round trip",
                  "properties": {
                    "baseUrl": "${mockServerUrl()}",
                    "apiKey": "$ROUND_TRIP_API_KEY",
                    "tenantId": "round-trip",
                    "templateSyncEnabled": false
                  }
                }
                """,
            )
        val configurationId = created.path("id").asText("")
        assertThat(configurationId).isNotBlank()

        val readBack = getJson("/api/v1/plugin/configuration/$configurationId")
        assertThat(readBack.path("properties").path("tenantId").asText("")).isEqualTo("round-trip")
        assertThat(readBack.toString()).describedAs("the API key is never handed back").doesNotContain(ROUND_TRIP_API_KEY)
        val stored =
            jdbcTemplate.queryForObject(
                "select properties::text from plugin_configuration where title = ?",
                String::class.java,
                "Contract round trip",
            )
        assertThat(stored).describedAs("the API key is stored encrypted").doesNotContain(ROUND_TRIP_API_KEY)

        val processDefinitionId =
            repositoryService
                .createDeployment()
                .addString("contract-round-trip.bpmn", ROUND_TRIP_BPMN)
                .deploy()
                .let { deployment ->
                    repositoryService
                        .createProcessDefinitionQuery()
                        .deploymentId(deployment.id)
                        .singleResult()!!
                        .id
                }

        val generateProperties =
            """
            {
              "actionConfigVersion": 1,
              "catalogId": "local/demo/municipality-demo",
              "templateId": "example-template",
              "outputFormat": "\"PDF\"",
              "filename": "\"round-trip.pdf\"",
              "dataMapping": "{\"firstName\": \"Jan\"}",
              "resultProcessVariable": "letter"
            }
            """
        createPluginLink(processDefinitionId, "generate", configurationId, "epistola-generate-document", generateProperties)
        createPluginLink(
            processDefinitionId,
            "check",
            configurationId,
            "epistola-check-job-status",
            """{"requestIdVariable": "letter", "statusVariable": "letterStatus"}""",
        )
        createPluginLink(
            processDefinitionId,
            "download",
            configurationId,
            "epistola-download-document",
            """{"documentVariable": "documentId", "storageTarget": "PROCESS_VARIABLE", "contentVariable": "letterContent"}""",
        )

        val links = getJson("/api/v1/process-link?processDefinitionId=$processDefinitionId&activityId=generate")
        val generateLink = links.values().single()
        assertThat(generateLink.path("pluginConfigurationId").asText("")).isEqualTo(configurationId)
        assertThat(generateLink.path("actionProperties")).isEqualTo(objectMapper.readTree(generateProperties))

        // The download names the document by id: the contract's example job reports none, so the
        // process supplies the one the example download serves.
        val instance =
            runtimeService.startProcessInstanceById(
                processDefinitionId,
                mapOf("documentId" to EXAMPLE_DOCUMENT_ID),
            )

        assertThat(runtimeService.createIncidentQuery().processInstanceId(instance.id).list())
            .describedAs("no step may have failed")
            .isEmpty()
        val variables = runtimeService.getVariables(instance.id)
        assertThat((variables["letter"] as Map<*, *>)["requestId"]).describedAs("letter: %s", variables["letter"]).isNotNull()
        assertThat(variables["letterStatus"]).isEqualTo("COMPLETED")
        assertThat(variables["letterContent"] as ByteArray).isNotEmpty()
    }

    private fun createPluginLink(
        processDefinitionId: String,
        activityId: String,
        configurationId: String,
        actionKey: String,
        actionProperties: String,
    ) {
        val body =
            """
            {
              "processLinkType": "plugin",
              "processDefinitionId": "$processDefinitionId",
              "activityId": "$activityId",
              "activityType": "bpmn:ServiceTask:start",
              "pluginConfigurationId": "$configurationId",
              "pluginActionDefinitionKey": "$actionKey",
              "actionProperties": $actionProperties
            }
            """
        val response = perform(post("/api/v1/process-link").contentType(MediaType.APPLICATION_JSON).content(body))
        assertThat(response.status).describedAs("creating the %s link: %s", activityId, response.contentAsString).isIn(200, 201, 204)
    }

    // --- HTTP as an administrator --------------------------------------------------------------------

    private fun getJson(url: String): JsonNode = readOk(perform(get(url)), url)

    private fun postJson(
        url: String,
        body: String,
    ): JsonNode = readOk(perform(post(url).contentType(MediaType.APPLICATION_JSON).content(body)), url)

    private fun readOk(
        response: org.springframework.mock.web.MockHttpServletResponse,
        url: String,
    ): JsonNode {
        assertThat(response.status).describedAs("%s answered: %s", url, response.contentAsString).isBetween(200, 299)
        return objectMapper.readTree(response.contentAsString.ifBlank { "{}" })
    }

    private fun perform(request: MockHttpServletRequestBuilder) =
        mockMvc.perform(request.with(authentication(admin()))).andReturn().response

    private fun admin(): JwtAuthenticationToken {
        val jwt =
            Jwt
                .withTokenValue("test")
                .header("alg", "none")
                .subject(UUID.randomUUID().toString())
                .claim("email", "admin@example.com")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build()
        return JwtAuthenticationToken(
            jwt,
            listOf(SimpleGrantedAuthority("ROLE_USER"), SimpleGrantedAuthority("ROLE_ADMIN")),
            "admin@example.com",
        )
    }

    companion object {
        private const val PLUGIN = "/api/v1/plugin/epistola"
        private const val ADMIN = "$PLUGIN/admin"

        /** The test-app's own connection (`config/app.pluginconfig.json`), pointed at the mock server. */
        private const val DEMO_CONFIGURATION_ID = "e6525773-1863-4e92-92a1-9ed79508a819"
        private const val API_KEY = "epk_contract_test"
        private const val ROUND_TRIP_API_KEY = "epk_round_trip_secret_0123456789"
        private const val EXAMPLE_DOCUMENT_ID = "550e8400-e29b-41d4-a716-446655440000"

        private val ROUND_TRIP_BPMN =
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                xmlns:camunda="http://camunda.org/schema/1.0/bpmn" id="contract-round-trip-definitions"
                targetNamespace="http://bpmn.io/schema/bpmn">
              <bpmn:process id="contract-round-trip" name="Contract round trip" isExecutable="true">
                <bpmn:startEvent id="start" />
                <bpmn:sequenceFlow id="to-generate" sourceRef="start" targetRef="generate" />
                <bpmn:serviceTask id="generate" name="Generate" camunda:expression="${'$'}{null}" />
                <bpmn:sequenceFlow id="to-check" sourceRef="generate" targetRef="check" />
                <bpmn:serviceTask id="check" name="Check" camunda:expression="${'$'}{null}" />
                <bpmn:sequenceFlow id="to-download" sourceRef="check" targetRef="download" />
                <bpmn:serviceTask id="download" name="Download" camunda:expression="${'$'}{null}" />
                <bpmn:sequenceFlow id="to-done" sourceRef="download" targetRef="done" />
                <bpmn:receiveTask id="done" name="Done" />
                <bpmn:sequenceFlow id="to-end" sourceRef="done" targetRef="end" />
                <bpmn:endEvent id="end" />
              </bpmn:process>
            </bpmn:definitions>
            """.trimIndent()

        @JvmStatic
        private val postgres = PostgreSQLContainer("postgres:16-alpine").apply { start() }

        @JvmStatic
        private val keycloak =
            GenericContainer<Nothing>(DockerImageName.parse("quay.io/keycloak/keycloak:26.1"))
                .apply {
                    withExposedPorts(8080)
                    withEnv("KC_BOOTSTRAP_ADMIN_USERNAME", "admin")
                    withEnv("KC_BOOTSTRAP_ADMIN_PASSWORD", "admin")
                    withCommand("start-dev")
                    waitingFor(Wait.forLogMessage(".*Listening on:.*", 1).withStartupTimeout(Duration.ofMinutes(3)))
                    start()
                }

        /** The contract the plugin's client is built from: `epistola.mock-server.version` (build.gradle.kts). */
        @JvmStatic
        private val mockServer =
            GenericContainer<Nothing>(
                DockerImageName.parse(
                    "ghcr.io/epistola-app/epistola-contract/mock-server:" + System.getProperty("epistola.mock-server.version"),
                ),
            ).apply {
                withExposedPorts(4010)
                waitingFor(
                    Wait
                        .forHttp("/tenants/test/catalogs")
                        .forStatusCode(200)
                        .withHeader("Authorization", "ApiKey test")
                        .withHeader("Accept", "application/vnd.epistola.v2+json"),
                )
                start()
            }

        private fun mockServerUrl() = "http://127.0.0.1:${mockServer.getMappedPort(4010)}"

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { postgres.jdbcUrl }
            registry.add("spring.datasource.username") { postgres.username }
            registry.add("spring.datasource.password") { postgres.password }
            val issuer = "http://127.0.0.1:${keycloak.getMappedPort(8080)}/realms/master"
            registry.add("spring.security.oauth2.client.provider.keycloakjwt.issuer-uri") { issuer }
            registry.add("spring.security.oauth2.client.provider.keycloakapi.issuer-uri") { issuer }
            // The test-app's connection reads `epistola.base-url`.
            registry.add("epistola.base-url") { mockServerUrl() }
        }
    }
}