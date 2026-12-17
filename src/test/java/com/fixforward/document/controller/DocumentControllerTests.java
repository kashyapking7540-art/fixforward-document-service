package com.fixforward.document.controller;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.UUID;

import com.fixforward.document.client.ProductServiceClient;
import com.fixforward.document.enums.DocumentType;
import com.fixforward.document.service.DocumentRetrievalService;
import com.fixforward.document.service.DocumentUploadService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

class DocumentControllerTests {

    @Test
    void doesNotUploadWhenProductIsNotAccessibleToCustomer() throws Exception {
        DocumentUploadService uploadService = mock(DocumentUploadService.class);
        ProductServiceClient productServiceClient = mock(ProductServiceClient.class);
        DocumentController controller = new DocumentController(
                uploadService, mock(DocumentRetrievalService.class), productServiceClient);
        UUID customerId = UUID.randomUUID();
        UUID productId = UUID.randomUUID();
        Jwt jwt = Jwt.withTokenValue("customer-token")
                .header("alg", "none")
                .claim("userId", customerId.toString())
                .build();
        doThrow(new ResponseStatusException(HttpStatus.NOT_FOUND))
                .when(productServiceClient).verifyProductOwnership(productId, "customer-token");

        assertThatThrownBy(() -> controller.uploadDocument(
                new MockMultipartFile("file", "invoice.txt", "text/plain", "invoice".getBytes()),
                DocumentType.INVOICE, productId, jwt))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("404");

        verify(uploadService, never()).upload(any(), any(), any(), any());
    }
}
