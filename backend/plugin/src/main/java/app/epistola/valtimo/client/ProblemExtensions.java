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

import app.epistola.client.EpistolaJson;
import app.epistola.client.infrastructure.Serializer;
import app.epistola.valtimo.logging.Failures;
import com.fasterxml.jackson.core.type.TypeReference;
import lombok.extern.slf4j.Slf4j;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A refusal's problem extensions as plain Java collections.
 *
 * <p>The contract client reads a problem response with its {@code Serializer}, a Jackson 2 mapper
 * that registers every Jackson module on the classpath. From Valtimo 13.58, Operaton's FEEL engine
 * puts {@code jackson-module-scala} there, so an extension such as {@code errors} arrives as a
 * Scala list of Scala maps, and every {@code instanceof List} or {@code Map} that reads it finds
 * nothing: the field a template refused would go unnamed. Writing the extensions back out with
 * that same mapper and reading them with the client's {@link EpistolaJson} mapper, which registers
 * only the modules it names, gives Java collections whatever the classpath holds. Drop this once
 * the contract client stops registering modules it did not choose.
 */
@Slf4j
public final class ProblemExtensions {

    private ProblemExtensions() {
    }

    public static Map<String, Object> asJava(Map<String, ?> extensions) {
        if (extensions == null || extensions.isEmpty()) {
            return Map.of();
        }
        try {
            String json = Serializer.getJacksonObjectMapper().writeValueAsString(extensions);
            return EpistolaJson.INSTANCE.getObjectMapper().readValue(json, new TypeReference<LinkedHashMap<String, Object>>() {
            });
        } catch (Exception e) {
            // The extensions can carry template data; the failure's class says enough.
            log.warn("Could not read the extensions of an Epistola problem response ({}); continuing without them",
                    Failures.describe(e));
            return Map.of();
        }
    }
}
