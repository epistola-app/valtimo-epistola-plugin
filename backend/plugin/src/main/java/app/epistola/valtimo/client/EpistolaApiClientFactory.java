/*
 * Copyright 2025 Epistola.
 *
 * Licensed under EUPL, Version 1.2 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://joinup.ec.europa.eu/collection/eupl/eupl-text-eupl-12
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * SPDX-License-Identifier: EUPL-1.2
 */
package app.epistola.valtimo.client;

import app.epistola.client.EpistolaClient;
import app.epistola.client.api.AttributesApi;
import app.epistola.client.api.CatalogsApi;
import app.epistola.client.api.EnvironmentsApi;
import app.epistola.client.api.GenerationApi;
import app.epistola.client.api.SystemApi;
import app.epistola.client.api.TemplatesApi;
import app.epistola.client.api.VariantsApi;
import app.epistola.client.identity.ClientIdentity;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.List;

/**
 * Factory for creating Epistola API clients with custom configuration.
 * <p>
 * Creates API client instances on demand with the specified base URL and API key.
 * This allows different plugin configurations to connect to different Epistola instances.
 * <p>
 * Every client is built by the contract's own {@link EpistolaClient} builder, which applies
 * the configuration the API expects: the Jackson mapper that omits unset properties rather
 * than writing them as {@code null}, the vendor and {@code application/problem+json} media
 * types, the RFC 9457 status handler that turns error responses into
 * {@code ProblemDetailException}, and {@code Authorization: ApiKey} authentication.
 * <p>
 * Every request also carries the contract's {@link ClientIdentity} headers
 * ({@code User-Agent} starting with {@code epistola-contract/<version>} and
 * {@code X-EP-Node-Id}), which v0.3+ of the contract requires.
 * <p>
 * All clients get a connect timeout so a hung TCP connect cannot block a BPMN
 * job-executor thread (or the collector's virtual thread) forever. The generated
 * request/response API clients ({@code createXApi}) additionally get a socket read
 * timeout; {@link #createRestClient} (used for the result-collector poll, document
 * download, preview, and catalog import) deliberately gets only the connect timeout
 * so a legitimately slow render or large transfer is not cut off.
 */
@Slf4j
public class EpistolaApiClientFactory {

    private static final String PRODUCT_NAME = "valtimo-epistola-plugin";

    private final ClientIdentity identity;
    private final Duration connectTimeout;
    private final Duration readTimeout;

    /** Defaults (10s connect, 30s read) for tests / callers that don't configure timeouts. */
    public EpistolaApiClientFactory() {
        this(Duration.ofSeconds(10), Duration.ofSeconds(30));
    }

    public EpistolaApiClientFactory(Duration connectTimeout, Duration readTimeout) {
        this.connectTimeout = connectTimeout;
        this.readTimeout = readTimeout;
        this.identity = ClientIdentity.Companion.builder()
                .product(PRODUCT_NAME, resolveProductVersion())
                .build();
    }

    /**
     * Create a GenerationApi client for document generation operations.
     */
    public GenerationApi createGenerationApi(String baseUrl, String apiKey) {
        return new GenerationApi(createApiRestClient(baseUrl, apiKey));
    }

    /**
     * Create a CatalogsApi client for catalog operations.
     */
    public CatalogsApi createCatalogsApi(String baseUrl, String apiKey) {
        return new CatalogsApi(createApiRestClient(baseUrl, apiKey));
    }

    /**
     * Create a TemplatesApi client for template operations.
     */
    public TemplatesApi createTemplatesApi(String baseUrl, String apiKey) {
        return new TemplatesApi(createApiRestClient(baseUrl, apiKey));
    }

    /**
     * Create an AttributesApi client for attribute definition operations.
     */
    public AttributesApi createAttributesApi(String baseUrl, String apiKey) {
        return new AttributesApi(createApiRestClient(baseUrl, apiKey));
    }

    /**
     * Create an EnvironmentsApi client for environment operations.
     */
    public EnvironmentsApi createEnvironmentsApi(String baseUrl, String apiKey) {
        return new EnvironmentsApi(createApiRestClient(baseUrl, apiKey));
    }

    /**
     * Create a VariantsApi client for variant operations.
     */
    public VariantsApi createVariantsApi(String baseUrl, String apiKey) {
        return new VariantsApi(createApiRestClient(baseUrl, apiKey));
    }

    /**
     * Create a SystemApi client for short health/version metadata calls.
     */
    public SystemApi createSystemApi(String baseUrl, String apiKey) {
        return new SystemApi(createApiRestClient(baseUrl, apiKey));
    }

    /**
     * GenerationApi bound to the <em>uncapped-read</em> client, for the binary operations
     * (document download, preview render) that are legitimately long-running.
     */
    public GenerationApi createLongRunningGenerationApi(String baseUrl, String apiKey) {
        return new GenerationApi(createRestClient(baseUrl, apiKey));
    }

    /**
     * CatalogsApi bound to the <em>uncapped-read</em> client, for catalog import.
     */
    public CatalogsApi createLongRunningCatalogsApi(String baseUrl, String apiKey) {
        return new CatalogsApi(createRestClient(baseUrl, apiKey));
    }

    /**
     * Create a RestClient with authentication and identity headers configured, with a
     * connect timeout but <em>no</em> read timeout.
     * <p>
     * Public for the result-collector's NDJSON stream, which the generated client does
     * not cover, and as the transport behind the {@code createLongRunningXApi} clients.
     * Read-timeout-sensitive request/response calls should go through the
     * {@code createXApi} clients instead.
     */
    public RestClient createRestClient(String baseUrl, String apiKey) {
        return buildRestClient(baseUrl, apiKey, false);
    }

    /**
     * RestClient for short request/response API calls — connect <em>and</em> read timeout.
     */
    private RestClient createApiRestClient(String baseUrl, String apiKey) {
        return buildRestClient(baseUrl, apiKey, true);
    }

    private RestClient buildRestClient(String baseUrl, String apiKey, boolean withReadTimeout) {
        // A null read timeout leaves reads uncapped, which is what streaming/large/long
        // operations need; short API calls pass true to cap it.
        RestClient client = EpistolaClient.INSTANCE.builder(baseUrl, apiKey)
                .identity(identity)
                .connectTimeout(connectTimeout)
                .readTimeout(withReadTimeout ? readTimeout : null)
                .build();
        return client.mutate().messageConverters(EpistolaApiClientFactory::preferContractJson).build();
    }

    /**
     * Leaves JSON to the contract client's own converter.
     *
     * <p>The client ({@code client-spring3-restclient}) adds its Jackson 2 converter, which omits
     * nulls and reads an unknown enum value as the default, and removes Spring's Jackson 2 one. On
     * Spring Framework 7 (Valtimo 13.58 and later) Spring's default is Jackson 3's converter
     * instead, which the client does not remove and which sits ahead of the client's, so it wrote
     * every request: with nulls, which the contract reads as values ({@code "registry": null} is a
     * blank registry name, and the generate request was refused). Removing it puts the client's
     * converter back in charge. Drop this once the contract ships a client built for Spring 7.
     */
    @SuppressWarnings("removal")
    static void preferContractJson(List<HttpMessageConverter<?>> converters) {
        converters.removeIf(converter -> converter instanceof JacksonJsonHttpMessageConverter);
    }

    /**
     * Resolve this product's version from the package metadata, falling back
     * to "unknown" when running outside a packaged JAR (e.g. during tests).
     */
    private String resolveProductVersion() {
        Package pkg = EpistolaApiClientFactory.class.getPackage();
        String version = pkg != null ? pkg.getImplementationVersion() : null;
        return version != null && !version.isBlank() ? version : "unknown";
    }
}
