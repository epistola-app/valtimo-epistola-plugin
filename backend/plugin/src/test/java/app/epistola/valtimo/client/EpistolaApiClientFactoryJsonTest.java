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

import app.epistola.client.api.GenerationApi;
import app.epistola.client.model.GenerateDocumentRequest;
import org.junit.jupiter.api.Test;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A request leaves in the contract client's JSON, not Spring's default.
 *
 * <p>Spring's default JSON converter writes a field the request left unset as {@code null}, and the
 * contract reads {@code "registry": null} as a blank registry name: the generate request was
 * refused. {@code client-spring4-restclient} installs its own converter in its place; the Spring 6
 * build of the client did not, on Spring 7.
 */
class EpistolaApiClientFactoryJsonTest {

    private final GenerateDocumentRequest request = new GenerateDocumentRequest(
            "acme", "letters", "invoice", Map.of("name", "x"),
            null, "english", null, null, "production", null, null, null, null);

    @Test
    void omitsTheFieldsARequestLeavesUnset() {
        String body = bodyOf(new EpistolaApiClientFactory().createRestClient("http://localhost:1", "key"));

        assertThat(body)
                .contains("\"variantKey\":\"english\"")
                .doesNotContain("null");
    }

    @Test
    void springsDefaultWouldSendThemAsNull() {
        // The precondition: without the contract client's converter, Spring's default writes the body.
        RestClient uncorrected = RestClient.builder()
                .messageConverters(converters -> assertThat(converters)
                        .anyMatch(JacksonJsonHttpMessageConverter.class::isInstance))
                .build();

        assertThat(bodyOf(uncorrected)).contains("\"registry\":null");
    }

    private String bodyOf(RestClient client) {
        AtomicReference<String> body = new AtomicReference<>();
        RestClient capturing = client.mutate()
                .baseUrl("http://localhost:1")
                .requestInterceptor((ClientHttpRequestInterceptor) (req, bytes, execution) -> {
                    body.set(new String(bytes));
                    throw new IOException("captured");
                })
                .build();
        try {
            new GenerationApi(capturing).generateDocument("tenant", request);
        } catch (RuntimeException expected) {
            // The interceptor stops the request once the body is captured.
        }
        assertThat(body.get()).as("request body").isNotNull();
        return body.get();
    }
}
