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

import app.epistola.client.infrastructure.Serializer;
import com.fasterxml.jackson.core.type.TypeReference;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ProblemExtensionsTest {

    private static final String PROBLEM_EXTENSIONS =
            "{\"errors\":[{\"field\":\"bsn\",\"message\":\"must not be blank\"}],\"version\":3}";

    @Test
    void theContractClientReadsExtensionsAsScalaCollections() throws Exception {
        // The precondition, as the client's problem handler reads them: Operaton's FEEL engine puts
        // jackson-module-scala on the classpath, and the client's mapper registers every module.
        Map<String, Object> asRead = clientRead();

        assertThat(asRead.get("errors")).isNotInstanceOf(List.class);
        assertThat(asRead.get("errors").getClass().getName()).startsWith("scala.");
    }

    @Test
    void givesJavaCollections() throws Exception {
        Map<String, Object> extensions = ProblemExtensions.asJava(clientRead());

        assertThat(extensions.get("errors")).isInstanceOf(List.class);
        List<?> errors = (List<?>) extensions.get("errors");
        assertThat(errors).singleElement().isInstanceOf(Map.class);
        assertThat(errors.get(0)).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.MAP).containsEntry("field", "bsn");
        assertThat(extensions).containsEntry("version", 3);
    }

    @Test
    void anAbsentOrEmptyMapIsEmpty() {
        assertThat(ProblemExtensions.asJava(null)).isEmpty();
        assertThat(ProblemExtensions.asJava(Map.of())).isEmpty();
    }

    private static Map<String, Object> clientRead() throws Exception {
        return Serializer.getJacksonObjectMapper().readValue(PROBLEM_EXTENSIONS, new TypeReference<Map<String, Object>>() {
        });
    }
}
