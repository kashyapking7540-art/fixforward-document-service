# FixForward Document Service API Reference

This document describes the customer-facing endpoints implemented by the current Document Service controllers and DTOs. It is a Markdown API reference; the repository does not currently configure Springdoc or a generated Swagger UI endpoint.

## Base URL

Local default:

```text
http://localhost:8089
```

All paths below are relative to the base URL.

## Authentication and ownership

All `/api/v1/documents` endpoints require a valid bearer JWT:

```http
Authorization: Bearer <customer-jwt>
```

The service validates Identity-issued RS256 JWT signatures using the configured JWKS endpoint and validates issuer, audience (`fixforward-api`) and standard time claims. It derives customer ownership from the verified `userId` claim and requires the `ROLE_CUSTOMER` authority. Legacy HS256 is disabled by default and is available only through explicit `JWT_LEGACY_HS256_ENABLED=true` for isolated migration/test environments.

The document owner is derived from the UUID-valued `userId` claim in the verified JWT. Clients cannot set or override the owner ID through a request field or URL parameter. Owner-scoped lookups return `404 Not Found` when a document is absent or belongs to another customer.

The health endpoint is public.

## Common values

### DocumentType

| Value | Meaning |
|---|---|
| `INVOICE` | Invoice |
| `WARRANTY` | Warranty |
| `USER_MANUAL` | User manual |
| `SERVICE_RECORD` | Service record |
| `REPAIR_PHOTO` | Repair photo |
| `REPAIR_VIDEO` | Repair video |
| `OTHER` | Other document category |

The document category does not itself determine the file extension accepted by the upload validator.

### Supported upload files

The upload validator checks the filename extension, declared MIME type, and file signature/header.

| Extension | Required content type | Maximum size |
|---|---|---:|
| `.pdf` | `application/pdf` | 25 MiB (26,214,400 bytes) |
| `.jpg`, `.jpeg` | `image/jpeg` | 15 MiB (15,728,640 bytes) |
| `.png` | `image/png` | 15 MiB (15,728,640 bytes) |
| `.mp4` | `video/mp4` | 100 MiB (104,857,600 bytes) |
| `.txt` | `text/plain` | 5 MiB (5,242,880 bytes) |

Spring multipart limits are 100 MB per file and 105 MB per request. The per-type limits above are also enforced by the upload service.

MP4 is an accepted upload type, but the current invoice/warranty text-extraction pipeline supports PDF, PNG, JPEG, and TXT only.

### Status enums

- `uploadStatus`: `PENDING`, `COMPLETED`, `FAILED`.
- `ocrStatus`: `NOT_STARTED`, `PROCESSING`, `COMPLETED`, `FAILED`, `NOT_APPLICABLE`.
- `extractionStatus`: `NOT_STARTED`, `PROCESSING`, `COMPLETED`, `FAILED`, `AWAITING_CONFIRMATION`, `CONFIRMED`.

## Endpoint summary

| Purpose | Method | Path | Authentication | Success |
|---|---|---|---|---:|
| Health | GET | `/actuator/health` | Public | 200 |
| Upload | POST | `/api/v1/documents` | Bearer JWT | 201 |
| Customer document list | GET | `/api/v1/documents` | Bearer JWT | 200 |
| Metadata | GET | `/api/v1/documents/{documentId}` | Bearer JWT | 200 |
| Download | GET | `/api/v1/documents/{documentId}/download` | Bearer JWT | 200 |
| Invoice text extraction | POST | `/api/v1/documents/{documentId}/extract-text` | Bearer JWT | 200 |
| Warranty text extraction | POST | `/api/v1/documents/{documentId}/extract-warranty-text` | Bearer JWT | 200 |
| Structured extraction | POST | `/api/v1/documents/{documentId}/extract-structured` | Bearer JWT | 200 |
| Customer confirmation | POST | `/api/v1/documents/{documentId}/confirm-extraction` | Bearer JWT | 200 |

---

## 1. Health check

**GET** `/actuator/health`

Public endpoint; no bearer token is required.

### Example

```http
GET /actuator/health
```

### Success — 200 OK

```json
{
  "status": "UP"
}
```

The response may contain additional Actuator health details depending on runtime configuration. `UP` is the primary health indicator.

---

## 2. Upload document

**POST** `/api/v1/documents`

Requires a bearer JWT. Content type is `multipart/form-data`.

### Multipart fields

| Field | Required | Type | Description |
|---|---|---|---|
| `file` | Yes | File | File to upload |
| `documentType` | Yes | Enum string | A value from `DocumentType` |
| `productId` | No | UUID string | Optional product reference; Product Service verifies access for the authenticated customer |

Do not submit `ownerId`; the service derives ownership from the authenticated JWT.

### Example

```bash
curl -X POST "http://localhost:8089/api/v1/documents" \
  -H "Authorization: Bearer <customer-jwt>" \
  -F "file=@sample-invoice.txt;type=text/plain" \
  -F "documentType=INVOICE" \
  -F "productId=22222222-2222-4222-8222-222222222222"
```

The optional `productId` field can be omitted. When supplied, Document Service forwards the customer's bearer token to Product Service and verifies product access before storing the file or metadata. Ownership is never inferred from the submitted UUID alone.

### Success — 201 Created

Response DTO: `DocumentUploadResponse`.

```json
{
  "id": "33333333-3333-4333-8333-333333333333",
  "ownerId": "11111111-1111-4111-8111-111111111111",
  "productId": "22222222-2222-4222-8222-222222222222",
  "documentType": "INVOICE",
  "originalFileName": "sample-invoice.txt",
  "contentType": "text/plain",
  "fileSize": 256,
  "uploadStatus": "COMPLETED",
  "ocrStatus": "NOT_STARTED",
  "extractionStatus": "NOT_STARTED",
  "createdAt": "2026-12-03T10:30:00"
}
```

All identifiers and values above are synthetic examples. The actual response contains generated identifiers and the uploaded file metadata.

### Behavior and validation

- The uploaded file must not be empty, and its original filename must be present.
- The extension must be supported.
- The declared MIME type must match the extension.
- The file signature/header must match the declared type.
- The file must not exceed the configured per-type maximum.
- File contents are written to private S3-compatible storage; metadata is persisted in PostgreSQL.
- `productId` is stored as an optional reference only after Product Service confirms the authenticated customer can access it. Product Service failures prevent the upload from proceeding.

### Relevant errors

| Status | Meaning |
|---:|---|
| 400 | Empty/missing file, missing filename, unsupported extension, missing/mismatched content type, invalid signature, or invalid document type |
| 401 | Missing/invalid authentication or invalid authenticated user identity |
| 404 | Product is missing or is not accessible to the authenticated customer |
| 413 | File exceeds its configured per-type maximum |
| 502 | Product Service rejected ownership verification or returned an invalid response |
| 503 | Product Service is unavailable, or ownership verification cannot be completed |

---

## 3. List the authenticated customer's documents

**GET** `/api/v1/documents`

Requires a customer Bearer JWT. The service derives the owner from the verified Identity `userId` claim and returns only that customer's document metadata, newest first. An empty collection returns `[]`. No owner ID is accepted from the client.

### Success — 200 OK

Returns an array of `DocumentResponse` objects, with the same fields as the single-document metadata endpoint.

## 4. Retrieve document metadata

**GET** `/api/v1/documents/{documentId}`

Requires a bearer JWT.

### Path parameter

| Parameter | Required | Type |
|---|---|---|
| `documentId` | Yes | UUID |

### Example

```bash
curl "http://localhost:8089/api/v1/documents/33333333-3333-4333-8333-333333333333" \
  -H "Authorization: Bearer <customer-jwt>"
```

### Success — 200 OK

Response DTO: `DocumentResponse`.

```json
{
  "id": "33333333-3333-4333-8333-333333333333",
  "ownerId": "11111111-1111-4111-8111-111111111111",
  "productId": null,
  "documentType": "INVOICE",
  "originalFileName": "sample-invoice.txt",
  "contentType": "text/plain",
  "fileSize": 256,
  "uploadStatus": "COMPLETED",
  "ocrStatus": "COMPLETED",
  "extractionStatus": "AWAITING_CONFIRMATION",
  "createdAt": "2026-12-03T10:30:00"
}
```

### Relevant errors

| Status | Meaning |
|---:|---|
| 401 | Missing/invalid authentication or invalid authenticated user identity |
| 404 | Document is absent or is not owned by the authenticated customer |

---

## 5. Download original document

**GET** `/api/v1/documents/{documentId}/download`

Requires a bearer JWT.

### Path parameter

| Parameter | Required | Type |
|---|---|---|
| `documentId` | Yes | UUID |

### Example

```bash
curl "http://localhost:8089/api/v1/documents/33333333-3333-4333-8333-333333333333/download" \
  -H "Authorization: Bearer <customer-jwt>" \
  --output downloaded-document
```

### Success — 200 OK

Returns the original file as a binary response. Headers include:

- `Content-Type`: stored content type, with `application/octet-stream` fallback if it cannot be parsed.
- `Content-Length`: stored file size.
- `Content-Disposition`: attachment with a sanitized original filename.

The endpoint streams the object from private storage. It does not return a public storage URL or expose the internal storage key.

### Relevant errors

| Status | Meaning |
|---:|---|
| 401 | Missing/invalid authentication or invalid authenticated user identity |
| 404 | Document is absent or is not owned by the authenticated customer |
| 409 | Upload is not complete and the document is unavailable for download |

---

## 6. Extract invoice text

**POST** `/api/v1/documents/{documentId}/extract-text`

Requires a bearer JWT. No request body is required.

### Path parameter

| Parameter | Required | Type |
|---|---|---|
| `documentId` | Yes | UUID |

### Example

```bash
curl -X POST \
  "http://localhost:8089/api/v1/documents/33333333-3333-4333-8333-333333333333/extract-text" \
  -H "Authorization: Bearer <customer-jwt>"
```

### Preconditions and behavior

- The document must belong to the authenticated customer.
- Its type must be `INVOICE`, and upload must be complete.
- An extraction already in progress is rejected.
- A completed non-blank OCR result is returned from storage.
- PDF text is extracted with PDFBox. Scanned PDF pages can be rendered and processed with Tesseract.
- PNG/JPEG use Tesseract; TXT is read as UTF-8.
- MP4 is not supported by this extraction endpoint.

### Success — 200 OK

Response DTO: `InvoiceTextExtractionResponse`.

```json
{
  "documentId": "33333333-3333-4333-8333-333333333333",
  "documentType": "INVOICE",
  "originalFileName": "sample-invoice.txt",
  "ocrStatus": "COMPLETED",
  "extractedText": "Synthetic invoice text for FixForward testing."
}
```

### Relevant errors

| Status | Meaning |
|---:|---|
| 400 | Document type is not INVOICE |
| 401 | Missing/invalid authentication or invalid authenticated user identity |
| 404 | Document is absent or is not owned by the authenticated customer |
| 409 | Upload is incomplete or extraction is already processing |
| 415 | Stored content type is unsupported for text extraction |
| 422 | Extraction failed or produced no readable text |

---

## 7. Extract warranty text

**POST** `/api/v1/documents/{documentId}/extract-warranty-text`

Requires a bearer JWT. No request body is required.

### Path parameter

| Parameter | Required | Type |
|---|---|---|
| `documentId` | Yes | UUID |

### Example

```bash
curl -X POST \
  "http://localhost:8089/api/v1/documents/44444444-4444-4444-8444-444444444444/extract-warranty-text" \
  -H "Authorization: Bearer <customer-jwt>"
```

The document must belong to the authenticated customer, have type `WARRANTY`, and have a completed upload. The same PDF, PNG, JPEG, and TXT extraction pipeline is used as for invoice text extraction.

### Success — 200 OK

Response DTO: `WarrantyTextExtractionResponse`.

```json
{
  "documentId": "44444444-4444-4444-8444-444444444444",
  "documentType": "WARRANTY",
  "originalFileName": "sample-warranty.txt",
  "ocrStatus": "COMPLETED",
  "warrantyText": "Synthetic warranty terms for FixForward testing."
}
```

### Relevant errors

| Status | Meaning |
|---:|---|
| 400 | Document type is not WARRANTY |
| 401 | Missing/invalid authentication or invalid authenticated user identity |
| 404 | Document is absent or is not owned by the authenticated customer |
| 409 | Upload is incomplete or extraction is already processing |
| 415 | Stored content type is unsupported for text extraction |
| 422 | Extraction failed or produced no readable text |

---

## 8. Extract structured invoice or warranty data

**POST** `/api/v1/documents/{documentId}/extract-structured`

Requires a bearer JWT. No request body is required.

### Path parameter

| Parameter | Required | Type |
|---|---|---|
| `documentId` | Yes | UUID |

### Example

```bash
curl -X POST \
  "http://localhost:8089/api/v1/documents/33333333-3333-4333-8333-333333333333/extract-structured" \
  -H "Authorization: Bearer <customer-jwt>"
```

### Preconditions

- The document must belong to the authenticated customer.
- Only `INVOICE` and `WARRANTY` are supported.
- Upload must be `COMPLETED`.
- OCR status must be `COMPLETED` and stored extracted text must be non-blank.
- A document already in `PROCESSING` cannot be submitted concurrently.
- A document already in `CONFIRMED` cannot be regenerated through this endpoint.
- A valid stored extraction in `AWAITING_CONFIRMATION` is validated and returned from cache.

### AI Service integration

After authorization and precondition checks, Document Service sends its internal request to AI Service:

```text
POST /api/v1/document-extractions
```

The internal request contains `documentId`, `documentType`, and the stored `extractedText`.

The local-development integration uses the `X-Service-Token` header populated from `AI_SERVICE_SHARED_TOKEN`. The customer's JWT is not forwarded.

The AI response is checked for document identity/type, schema, confidence, formats, and evidence grounded in the OCR text before it is persisted.

### Success — 200 OK

Response DTO: `DocumentStructuredExtractionResponse`.

```json
{
  "documentId": "33333333-3333-4333-8333-333333333333",
  "documentType": "INVOICE",
  "extractionStatus": "AWAITING_CONFIRMATION",
  "schemaVersion": "example-schema-version",
  "fields": {
    "brand": {
      "value": "FixForward",
      "confidence": 0.98,
      "evidence": "Brand: FixForward"
    },
    "productCategory": {
      "value": "Laptop",
      "confidence": 0.96,
      "evidence": "Product: Laptop"
    },
    "modelNumber": {
      "value": "FF-LAPTOP-15",
      "confidence": 0.95,
      "evidence": "Model: FF-LAPTOP-15"
    },
    "serialNumber": {
      "value": "FF-SYNTHETIC-0001",
      "confidence": 0.94,
      "evidence": "Serial: FF-SYNTHETIC-0001"
    },
    "purchaseDate": {
      "value": "2026-07-15",
      "confidence": 0.96,
      "evidence": "Purchase date: 2026-07-15"
    },
    "purchasePrice": {
      "value": "89999.00",
      "confidence": 0.95,
      "evidence": "Total: 89999.00"
    },
    "currency": {
      "value": "INR",
      "confidence": 0.99,
      "evidence": "Currency: INR"
    },
    "warrantyPeriodMonths": {
      "value": 24,
      "confidence": 0.94,
      "evidence": "Warranty: 24 months"
    },
    "warrantyStartDate": {
      "value": "2026-07-15",
      "confidence": 0.93,
      "evidence": "Warranty start: 2026-07-15"
    },
    "warrantyEndDate": {
      "value": "2028-07-14",
      "confidence": 0.93,
      "evidence": "Warranty end: 2028-07-14"
    },
    "coverageDetails": {
      "value": "Manufacturing defects",
      "confidence": 0.91,
      "evidence": "Coverage: Manufacturing defects"
    },
    "exclusions": {
      "value": "Physical damage",
      "confidence": 0.90,
      "evidence": "Exclusions: Physical damage"
    }
  }
}
```

This is a synthetic illustration of the response DTO shape. Actual values, confidence, evidence, and schema version are supplied by AI Service.

### Relevant errors

| Status | Meaning |
|---:|---|
| 400 | Unsupported document type |
| 401 | Missing/invalid authentication or invalid authenticated user identity |
| 404 | Document is absent or is not owned by the authenticated customer |
| 409 | Upload/OCR is incomplete, extraction is already processing, or extraction is confirmed |
| 502 | AI Service returned invalid/unreadable data or an upstream failure other than 503 |
| 503 | AI Service authentication is not configured or AI Service is unavailable |

A cached extraction that fails stored-result revalidation can return `500 Internal Server Error`.

---

## 9. Confirm extracted information

**POST** `/api/v1/documents/{documentId}/confirm-extraction`

Requires a bearer JWT.

### Path parameter

| Parameter | Required | Type |
|---|---|---|
| `documentId` | Yes | UUID |

### Request body

The request contains a non-null `fields` object with the values reviewed and approved by the customer.

```json
{
  "fields": {
    "brand": "FixForward",
    "productCategory": "Laptop",
    "modelNumber": "FF-LAPTOP-15",
    "serialNumber": "FF-SYNTHETIC-0001",
    "purchaseDate": "2026-07-15",
    "purchasePrice": "89999.00",
    "currency": "INR",
    "warrantyPeriodMonths": 24,
    "warrantyStartDate": "2026-07-15",
    "warrantyEndDate": "2028-07-14",
    "coverageDetails": "Manufacturing defects and hardware faults",
    "exclusions": "Physical damage and liquid damage"
  }
}
```

### Customer-approved fields

| Field | JSON type | Validation |
|---|---|---|
| `brand` | String or null | Optional |
| `productCategory` | String or null | Optional |
| `modelNumber` | String or null | Optional |
| `serialNumber` | String or null | Optional |
| `purchaseDate` | String or null | ISO `yyyy-MM-dd` when supplied |
| `purchasePrice` | String or null | Non-negative decimal string when supplied |
| `currency` | String or null | Three uppercase letters when supplied |
| `warrantyPeriodMonths` | Integer or null | Positive when supplied |
| `warrantyStartDate` | String or null | ISO `yyyy-MM-dd` when supplied |
| `warrantyEndDate` | String or null | ISO `yyyy-MM-dd` when supplied |
| `coverageDetails` | String or null | Optional |
| `exclusions` | String or null | Optional |

The `fields` object must be present and non-null. Its individual fields may be null, so partial confirmation is supported.

Normalization and validation:

- Leading/trailing whitespace is removed.
- Blank strings are normalized to null.
- Supplied dates must parse as ISO `yyyy-MM-dd`.
- Purchase price must be a valid non-negative decimal string.
- Currency must match `[A-Z]{3}`.
- A supplied warranty period must be greater than zero.
- Warranty end date cannot precede warranty start date when both are supplied.
- AI confidence and evidence are not part of the customer confirmation request.

### Preconditions

- Document must belong to the authenticated customer.
- Document type must be `INVOICE` or `WARRANTY`.
- Extraction status must be `AWAITING_CONFIRMATION`.
- Stored structured AI extraction JSON must be present.

The confirmation operation updates approved values, timestamp, and extraction status atomically. A competing or repeated confirmation is rejected.

### Success — 200 OK

Response DTO: `DocumentExtractionConfirmationResponse`.

```json
{
  "documentId": "33333333-3333-4333-8333-333333333333",
  "documentType": "INVOICE",
  "extractionStatus": "CONFIRMED",
  "confirmedAt": "2026-12-03T11:30:00",
  "fields": {
    "brand": "FixForward",
    "productCategory": "Laptop",
    "modelNumber": "FF-LAPTOP-15",
    "serialNumber": "FF-SYNTHETIC-0001",
    "purchaseDate": "2026-07-15",
    "purchasePrice": "89999.00",
    "currency": "INR",
    "warrantyPeriodMonths": 24,
    "warrantyStartDate": "2026-07-15",
    "warrantyEndDate": "2028-07-14",
    "coverageDetails": "Manufacturing defects and hardware faults",
    "exclusions": "Physical damage and liquid damage"
  }
}
```

### Relevant errors

| Status | Meaning |
|---:|---|
| 400 | Unsupported document type or invalid customer-approved fields |
| 401 | Missing/invalid authentication or invalid authenticated user identity |
| 404 | Document is absent or is not owned by the authenticated customer |
| 409 | Document is not awaiting confirmation, AI extraction is unavailable, or confirmation/state update has already occurred |
| 500 | Customer-approved fields could not be serialized |

### Persistence

Customer-approved fields are stored separately from original OCR text (`extracted_text`) and original AI structured extraction (`structured_extraction_json`).

Approved values are stored in `confirmed_extraction_json`, with `confirmed_at` recording the confirmation time. Successful confirmation changes the state to `CONFIRMED`.

This service does not itself propagate confirmed values into Product Passport. That is a separate integration responsibility.

---

## Workflow examples

### Invoice

```text
POST /api/v1/documents
GET  /api/v1/documents/{documentId}
GET  /api/v1/documents/{documentId}/download
POST /api/v1/documents/{documentId}/extract-text
POST /api/v1/documents/{documentId}/extract-structured
POST /api/v1/documents/{documentId}/confirm-extraction
GET  /api/v1/documents/{documentId}
```

### Warranty

```text
POST /api/v1/documents
POST /api/v1/documents/{documentId}/extract-warranty-text
POST /api/v1/documents/{documentId}/extract-structured
POST /api/v1/documents/{documentId}/confirm-extraction
```

The metadata state after successful customer confirmation is `CONFIRMED`.

## Internal integration boundary

The AI Service route `POST /api/v1/document-extractions` is an internal service-to-service endpoint, not a customer-facing Document Service route.

Document Service sends the authorized document ID, type, and stored OCR text using the local-development `X-Service-Token` header. Do not expose the shared service token to customer clients. This token mechanism is not the final production service authentication contract.
