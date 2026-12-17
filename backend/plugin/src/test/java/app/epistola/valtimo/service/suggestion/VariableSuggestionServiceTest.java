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
package app.epistola.valtimo.service.suggestion;

import com.ritense.document.domain.DocumentDefinition;
import com.ritense.document.service.DocumentDefinitionService;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class VariableSuggestionServiceTest {

    @Test
    void readsASchemaWhoseTypeIsAUnion() {
        // A union type is common in a case schema. Jackson 2 read it as "" and Jackson 3 throws,
        // which emptied every suggestion for the case.
        var schema = JsonMapper.builder().build().readTree("""
                {"properties": {
                  "naam": {"type": ["string", "null"]},
                  "adres": {"type": "object", "properties": {"straat": {"type": "string"}}}
                }}""");
        DocumentDefinition definition = mock(DocumentDefinition.class);
        when(definition.schema()).thenReturn(schema);
        DocumentDefinitionService definitions = mock(DocumentDefinitionService.class);
        doReturn(Optional.of(definition)).when(definitions).findActiveByName("vergunning");

        var suggestions = new VariableSuggestionService(definitions, mock(ProcessVariableDiscoveryService.class))
                .getSuggestions("vergunning", null);

        assertThat(suggestions.doc()).containsExactly("naam", "adres", "adres.straat");
    }
}
