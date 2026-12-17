package com.fixforward.document.controller;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.List;

import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import com.fixforward.document.client.ProductServiceClient;
import com.fixforward.document.dto.DocumentResponse;
import com.fixforward.document.dto.DocumentUploadResponse;
import com.fixforward.document.entity.Document;
import com.fixforward.document.enums.DocumentType;
import com.fixforward.document.service.DocumentDownload;
import com.fixforward.document.service.DocumentRetrievalService;
import com.fixforward.document.service.DocumentUploadService;

@RestController
@RequestMapping("/api/v1/documents")
public class DocumentController {

    private final DocumentUploadService documentUploadService;
    private final DocumentRetrievalService documentRetrievalService;
    private final ProductServiceClient productServiceClient;

    public DocumentController(
            DocumentUploadService documentUploadService,
            DocumentRetrievalService documentRetrievalService,
            ProductServiceClient productServiceClient) {
        this.documentUploadService = documentUploadService;
        this.documentRetrievalService = documentRetrievalService;
        this.productServiceClient = productServiceClient;
    }

    @PostMapping(consumes = "multipart/form-data")
    public ResponseEntity<DocumentUploadResponse> uploadDocument(
            @RequestParam("file") MultipartFile file,
            @RequestParam("documentType") DocumentType documentType,
            @RequestParam(value = "productId", required = false) UUID productId,
            @AuthenticationPrincipal Jwt jwt) throws IOException {

        UUID ownerId = authenticatedOwnerId(jwt);

        // Verify the product before writing bytes to object storage or metadata to PostgreSQL.
        if (productId != null) {
            productServiceClient.verifyProductOwnership(productId, jwt.getTokenValue());
        }

        Document document = documentUploadService.upload(file, documentType, ownerId, productId);

        return ResponseEntity.status(HttpStatus.CREATED).body(DocumentUploadResponse.from(document));
    }

    @GetMapping
    public ResponseEntity<List<DocumentResponse>> getCustomerDocuments(@AuthenticationPrincipal Jwt jwt) {
        UUID ownerId = authenticatedOwnerId(jwt);
        List<DocumentResponse> documents = documentRetrievalService.getDocuments(ownerId)
                .stream().map(DocumentResponse::from).toList();
        return ResponseEntity.ok(documents);
    }

    @GetMapping("/{documentId}")
    public ResponseEntity<DocumentResponse> getDocument(
            @PathVariable UUID documentId, @AuthenticationPrincipal Jwt jwt) {
        UUID ownerId = authenticatedOwnerId(jwt);
        Document document = documentRetrievalService.getDocument(documentId, ownerId);
        return ResponseEntity.ok(DocumentResponse.from(document));
    }

    @GetMapping("/{documentId}/download")
    public ResponseEntity<InputStreamResource> downloadDocument(
            @PathVariable UUID documentId, @AuthenticationPrincipal Jwt jwt) {
        UUID ownerId = authenticatedOwnerId(jwt);
        DocumentDownload download = documentRetrievalService.downloadDocument(documentId, ownerId);
        Document document = download.document();

        String filename = document.getOriginalFileName();
        if (filename == null || filename.isBlank()) {
            filename = "document";
        }
        filename = filename.replaceAll("[\\\\/\\r\\n\\p{Cntrl}]", "_");

        MediaType mediaType = MediaType.APPLICATION_OCTET_STREAM;
        try {
            mediaType = MediaType.parseMediaType(document.getContentType());
        } catch (IllegalArgumentException ignored) {
            // Retain safe binary fallback.
        }

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(mediaType);
        headers.setContentLength(document.getFileSize());
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename(filename, StandardCharsets.UTF_8).build());

        return ResponseEntity.ok().headers(headers).body(new InputStreamResource(download.inputStream()));
    }

    private UUID authenticatedOwnerId(Jwt jwt) {
        try {
            if (jwt == null) {
                throw new IllegalArgumentException("JWT is missing");
            }
            String userIdClaim = jwt.getClaimAsString("userId");
            if (userIdClaim == null || userIdClaim.isBlank()) {
                throw new IllegalArgumentException("JWT userId claim is missing");
            }
            return UUID.fromString(userIdClaim);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                    "Authenticated user ID is missing or invalid", exception);
        }
    }
}
