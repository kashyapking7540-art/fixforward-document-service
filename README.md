# FixForward Document Service

Document management microservice for FixForward. It provides authenticated document upload and retrieval, private S3-compatible storage, file validation, invoice and warranty text extraction, AI-assisted structured extraction, and customer confirmation of extracted information.

## Technology stack

| Component | Technology |
|---|---|
| Language | Java 21 |
| Framework | Spring Boot 4.2.0 |
| Build | Maven Wrapper 3.10.2 |
| Database | PostgreSQL |
| Database migrations | Flyway |
| Object storage | MinIO or another S3-compatible service |
| OCR | Tesseract |
| PDF processing | Apache PDFBox |
| Authentication | Spring Security OAuth2 Resource Server, Identity RS256/JWKS (legacy HS256 opt-in only) |
| AI extraction | FixForward AI Service |
| Container | Docker, multi-stage build |
| CI | GitHub Actions |

## Service responsibilities

The Document Service:

- Lists the authenticated customer's documents using an owner-scoped metadata collection endpoint.
- Accepts customer-authenticated document uploads.
- Verifies an optional `productId` through Product Service with the customer's bearer token before storing the upload.
- Validates supported extensions, declared content types, file signatures, and file sizes.
- Stores file contents in private S3-compatible object storage.
- Stores document metadata and workflow statuses in PostgreSQL.
- Enforces customer-role authorization and document ownership using the Identity-issued RS256 JWT `userId` claim.
- Extracts text from invoice and warranty documents.
- Requests structured invoice and warranty extraction from AI Service.
- Stores AI extraction separately from the customer's confirmed values.
- Allows the authenticated customer to review, correct, and confirm extracted information.

### Document processing flow

1. A customer uploads an invoice, warranty, or another supported document.
2. The file is validated and stored in private object storage.
3. Document metadata is stored in PostgreSQL.
4. The customer can retrieve metadata or download the original file.
5. Invoice or warranty text extraction is performed when requested.
6. Structured extraction is requested from AI Service after successful OCR.
7. The customer reviews and submits the approved fields.
8. Customer-approved values are persisted separately from original OCR text and AI extraction JSON.

AI extraction is not customer confirmation. A structured extraction remains in `AWAITING_CONFIRMATION` until the customer confirmation endpoint succeeds.

## Repository layout

```text
fixforward-document-service/
├── .github/
│   └── workflows/
│       └── document-service-ci.yml
├── .mvn/
│   └── wrapper/
├── docs/
│   └── API.md
├── postman/
│   ├── collections/
│   ├── environments/
│   ├── evidence/
│   └── fixtures/
├── src/
│   ├── main/
│   │   ├── java/
│   │   └── resources/
│   │       ├── application.properties
│   │       └── db/migration/
│   └── test/
├── .dockerignore
├── .env.example
├── .gitignore
├── Dockerfile
├── mvnw
├── mvnw.cmd
├── pom.xml
└── README.md
```

## Prerequisites

For local development:

- Java Development Kit 21.
- Git.
- Docker Desktop or another Docker Engine.
- PostgreSQL.
- MinIO or another S3-compatible object-storage service.
- Tesseract OCR for OCR operations.
- FixForward Identity Service for issuing compatible customer JWTs.
- FixForward AI Service for structured extraction operations.

The default local application port is `8089`, unless overridden through Spring Boot configuration.

The PostgreSQL database and S3 bucket must exist and be accessible before the application is used. Flyway applies the Document Service migrations during application startup.

## Configuration

The application imports an optional `.env` file from the repository root.

Create a local file:

```powershell
Copy-Item .env.example .env
notepad .env
```

Replace all example values before starting the application.

### Environment variables

| Variable | Required | Purpose / default |
|---|---|---|
| `DB_URL` | Yes | JDBC URL for the Document Service PostgreSQL database |
| `DB_USERNAME` | Yes | PostgreSQL username |
| `DB_PASSWORD` | Yes | PostgreSQL password |
| `S3_ENDPOINT` | Yes | MinIO or S3-compatible endpoint |
| `S3_ACCESS_KEY` | Yes | Object-storage access key |
| `S3_SECRET_KEY` | Yes | Object-storage secret key |
| `S3_BUCKET` | Yes | Existing private bucket used by Document Service |
| `S3_REGION` | No | Defaults to `us-east-1` |
| `JWT_JWKS_URI` | Yes | Identity Service JWKS endpoint; default `http://localhost:8080/oauth2/jwks` |
| `JWT_ISSUER` | Yes | Expected Identity issuer; default `http://localhost:8080` |
| `JWT_AUDIENCE` | Yes | Expected customer API audience; default `fixforward-api` |
| `JWT_LEGACY_HS256_ENABLED` | No | Defaults to `false`; explicit opt-in only for isolated tests/migration |
| `JWT_SECRET` | Conditional | Base64 legacy HMAC key; required only when legacy HS256 is enabled |
| `TESSERACT_PATH` | No | Defaults to `C:/Program Files/Tesseract-OCR/tesseract.exe` in the Windows configuration; Docker sets `/usr/bin/tesseract` |
| `TESSERACT_LANGUAGE` | No | Defaults to `eng` |
| `TESSERACT_ENGINE_MODE` | No | Defaults to `1` |
| `TESSERACT_PAGE_SEGMENTATION_MODE` | No | Defaults to `3` |
| `TESSERACT_TIMEOUT_SECONDS` | No | Defaults to `60` |
| `AI_SERVICE_BASE_URL` | No | Defaults to `http://localhost:8084` |
| `AI_SERVICE_SHARED_TOKEN` | No | Defaults to blank; structured extraction requires a configured token accepted by AI Service |

### Security notes

- Do not copy Identity's private signing key into Document Service. RS256 verification uses the public JWKS endpoint.
- Keep `JWT_LEGACY_HS256_ENABLED=false` in production. If temporarily enabled for legacy tests, `JWT_SECRET` must be a synthetic Base64-encoded key with at least 32 decoded bytes.
- Never use a public placeholder key as a production signing key.
- `AI_SERVICE_SHARED_TOKEN` is a local-development service-to-service mechanism. It is not the production service authentication contract.
- Never commit `.env`, passwords, JWTs, signing keys, storage credentials, or real customer documents.
- `.env` is excluded by `.gitignore` and `.dockerignore`.
- `.env.example` contains placeholders only.

## Local development

### Verify Java and Maven

```powershell
java -version
.\mvnw.cmd -version
```

Expected runtime: Java 21 and Maven Wrapper 3.10.2.

### Build and run tests

```powershell
.\mvnw.cmd clean verify
```

The PostgreSQL service and required local configuration must be available for the full verification suite.

Optional S3 integration test:

```powershell
.\mvnw.cmd -Ds3.integration.enabled=true test
```

The S3 integration test requires a reachable S3-compatible service and a suitable test bucket.

Optional Tesseract integration test (Windows example):

```powershell
.\mvnw.cmd "-Dtesseract.integration.enabled=true" "-Dfixforward.ocr.test-executable=C:/Program Files/Tesseract-OCR/tesseract.exe" test
```

The Tesseract integration test requires the executable and English language data. The opt-in integration tests are not both enabled by default.

### Start the service

```powershell
.\mvnw.cmd spring-boot:run
```

Default application URL: `http://localhost:8089`.

### Health verification

```powershell
Invoke-RestMethod -Uri "http://localhost:8089/actuator/health" -Method Get
```

Expected primary status:

```json
{
  "status": "UP"
}
```

The health endpoint is accessible without a customer JWT.

## Docker

K3.16 introduced a multi-stage Dockerfile with:

- Java 21 JDK build stage and Java 21 JRE runtime stage.
- Tesseract OCR and English language data.
- Non-root `app` runtime user.
- Application port `8089`.
- No local `.env` or build output copied into the runtime image.

### Build

Run from the repository root:

```powershell
docker build -t fixforward-document-service:local .
```

### Run

The database, S3-compatible storage, and AI Service must be reachable from the container.

When dependencies run directly on the Windows host with Docker Desktop, use `host.docker.internal` instead of `localhost` for host addresses.

Example:

```powershell
docker run --rm `
  --name fixforward-document-service `
  --publish 8089:8089 `
  --env-file .env `
  --env DB_URL="jdbc:postgresql://host.docker.internal:5432/fixforward_document_db" `
  --env S3_ENDPOINT="http://host.docker.internal:9000" `
  --env AI_SERVICE_BASE_URL="http://host.docker.internal:8084" `
  fixforward-document-service:local
```

Adjust the database name, port, storage endpoint, and AI Service address to match your environment. The explicit `--env` values override corresponding values from `--env-file`.

The image sets `TESSERACT_PATH=/usr/bin/tesseract`; do not override it with the Windows executable path in Docker.

If dependencies run in other containers, connect them over a shared Docker network and use their service/container DNS names instead of `localhost`.

Verify:

```powershell
Invoke-RestMethod -Uri "http://localhost:8089/actuator/health" -Method Get
```

The Docker image is built for validation and local use. Registry publishing and deployment are outside K3.16.

## GitHub Actions CI

Workflow: `.github/workflows/document-service-ci.yml`.

It runs for pushes to `main` and pull requests targeting `main`. The workflow:

1. Checks out the repository.
2. Sets up Java 21 and Maven dependency caching.
3. Starts a disposable PostgreSQL 17 service.
4. Installs Tesseract and English language data.
5. Runs Maven `verify` with the Tesseract integration test enabled.
6. Builds the Docker image.
7. Verifies the image's non-root user, JAR, and OCR language.
8. Starts the container and checks `/actuator/health`.

CI uses disposable test-only configuration. S3 integration remains opt-in and is not enabled by this workflow. CI does not publish or deploy the image.

## API reference

See **[docs/API.md](docs/API.md)** for the nine implemented customer-facing endpoints, authentication, ownership rules, parameters, synthetic examples, workflow preconditions, and relevant HTTP status codes.

The repository currently maintains this Markdown reference. A Springdoc-generated OpenAPI or Swagger UI endpoint is not configured in the current Maven project.

## Postman API testing

K3.15 Postman assets are available under `postman/`. Start with [postman/README-K3.15.md](postman/README-K3.15.md).

The collection includes synthetic invoice and warranty fixtures, positive workflows, authentication/ownership checks, and file validation scenarios. Never export or commit live bearer tokens or account credentials.

## Data and integration boundaries

- Document ownership is derived from the verified JWT `userId` claim; clients cannot supply or override it.
- Metadata and downloads are owner-scoped.
- File contents are stored in private S3-compatible storage. Storage keys are not public download URLs.
- When `productId` is supplied, Product Service verifies that the authenticated customer can access the product before any file bytes or metadata are stored.
- A missing or inaccessible product rejects the upload; Product Service communication failures also fail the upload rather than accepting an unverified reference.
- OCR text and AI structured extraction are persisted separately.
- AI-extracted fields are not customer-approved until the confirmation endpoint succeeds.
- Customer-approved values are stored separately from original OCR text and AI extraction JSON.
- Confirmed values are not propagated into Product Passport by this service; that remains a separate integration responsibility.

This documentation describes implemented behavior. It does not claim unimplemented API operations, production AI authentication, image publishing, or deployment capabilities.
