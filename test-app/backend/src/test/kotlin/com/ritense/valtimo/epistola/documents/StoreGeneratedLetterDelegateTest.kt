// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2
package com.ritense.valtimo.epistola.documents

import com.ritense.document.service.DocumentService
import com.ritense.resource.service.ResourceService
import com.ritense.resource.service.TemporaryResourceStorageService
import com.ritense.valtimo.contract.document.event.DocumentRelatedFileSubmittedEvent
import com.ritense.valtimo.contract.resource.Resource
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.RETURNS_DEEP_STUBS
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.operaton.bpm.engine.delegate.DelegateExecution
import org.springframework.context.ApplicationEventPublisher
import java.util.UUID

/**
 * The stored letter is related to the case under the case's own document definition. The old
 * convention, the process key up to its first dash, named the wrong case type for a key with a dash
 * (`training-omgevingsvergunning` became `training`) and for a case type imported under a key of
 * its own while its process keeps the original key.
 */
class StoreGeneratedLetterDelegateTest {
    private val caseDocumentId = UUID.randomUUID()
    private val resourceId = UUID.randomUUID()

    private val temporaryStorage = mock<TemporaryResourceStorageService>()
    private val resourceService = mock<ResourceService>()
    private val events = mock<ApplicationEventPublisher>()
    private val documentService = mock<DocumentService>(defaultAnswer = RETURNS_DEEP_STUBS)
    private val delegate = StoreGeneratedLetterDelegate(temporaryStorage, resourceService, events, documentService)

    @Test
    fun `relates the letter under the case document's own definition`() {
        whenever(documentService.get(caseDocumentId.toString()).definitionId().name()).thenReturn("omgevingsvergunning-sam")

        delegate.execute(execution())

        val event = argumentCaptor<DocumentRelatedFileSubmittedEvent>()
        verify(events).publishEvent(event.capture())
        assertThat(event.firstValue.documentId).isEqualTo(caseDocumentId)
        assertThat(event.firstValue.resourceId).isEqualTo(resourceId)
        assertThat(event.firstValue.documentDefinitionName).isEqualTo("omgevingsvergunning-sam")
    }

    @Test
    fun `an explicit documentDefinitionName still wins`() {
        whenever(documentService.get(caseDocumentId.toString()).definitionId().name()).thenReturn("omgevingsvergunning-sam")

        delegate.execute(execution(documentDefinitionName = "correspondentie"))

        val event = argumentCaptor<DocumentRelatedFileSubmittedEvent>()
        verify(events).publishEvent(event.capture())
        assertThat(event.firstValue.documentDefinitionName).isEqualTo("correspondentie")
    }

    private fun execution(documentDefinitionName: String? = null): DelegateExecution {
        val execution = mock<DelegateExecution>(defaultAnswer = RETURNS_DEEP_STUBS)
        whenever(execution.getVariable("resourceIdVariable")).thenReturn("besluitbriefResourceId")
        whenever(execution.getVariable("besluitbriefResourceId")).thenReturn("temp-1")
        whenever(execution.getVariable("fileName")).thenReturn("besluit.pdf")
        whenever(execution.getVariable("documentDefinitionName")).thenReturn(documentDefinitionName)
        whenever(execution.processBusinessKey).thenReturn(caseDocumentId.toString())
        whenever(execution.processDefinitionId).thenReturn("training-omgevingsvergunning:1:abc")
        whenever(temporaryStorage.getResourceContentAsInputStream("temp-1")).thenReturn("%PDF".byteInputStream())
        val stored = mock<Resource>()
        whenever(stored.id()).thenReturn(resourceId)
        whenever(resourceService.store(any<String>(), any<com.ritense.resource.service.request.RawFileUploadRequest>())).thenReturn(stored)
        return execution
    }
}