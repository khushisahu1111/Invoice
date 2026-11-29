# Architecture

## 1. What the system does

A clerk uploads one supplier invoice (PDF or image). The system:

1. Sends the file to an AI model (**Google Gemini, free tier**), which returns the invoice fields as JSON. Each field comes with a confidence level and the text it was read from.
2. Runs **plain Java checks** on those fields: arithmetic, VAT, dates, required fields.
3. Checks for **duplicates** against invoices already confirmed (stored in **MongoDB Atlas**).
4. Gives the invoice a status (**READY 🟢 / REVIEW 🟡 / BLOCKED 🔴**) with a list of reasons.
5. Shows everything on one web page. The clerk can correct fields, re-check, and confirm.

**Core principle: the AI only reads the invoice. It never decides anything.** All checks and the status come from plain code with unit tests. Nothing is ever paid or auto-approved.

## 2. Tech stack (fixed, do not change without asking)

| Layer | Technology | Notes |
|---|---|---|
| Language | Java 21 | Already installed |
| Framework | Spring Boot (latest stable from start.spring.io), Maven Wrapper | Starters: `web`, `validation`, `data-mongodb` (Mongo added in phase 4) |
| HTTP client | Spring `RestClient` | No Gemini SDK, just a plain REST call |
| JSON | Jackson (comes with Spring Boot) | |
| Frontend | Plain HTML + CSS + vanilla JavaScript in `src/main/resources/static/` | No framework, no build step, no CDN libraries |
| AI | Gemini API `generateContent`, model set in config (default `gemini-2.5-flash`) | Free key from https://aistudio.google.com |
| Database | MongoDB Atlas M0 (free) | One collection: `invoices` |
| Tests | JUnit 5 + AssertJ + Spring MockMvc (from `spring-boot-starter-test`) | |
| Hosting | Render free web service, Docker runtime | Render builds the Dockerfile |

## 3. Component diagram

```
┌──────────────────────── Browser ────────────────────────┐
│ index.html + app.js + style.css                          │
│  [Upload] → [File preview] [Status banner] [Fields table] │
│             [Line items] [Re-check] [Confirm] [History]   │
└───────────────┬──────────────────────────────────────────┘
                │ fetch() JSON / multipart (same origin)
┌───────────────▼──────────── Spring Boot ─────────────────┐
│ InvoiceController  (/api/invoices/...)                    │
│   │                                                       │
│   ├─► FileGuard ─────────── checks type/size/magic bytes  │
│   ├─► ExtractionService ─► GeminiClient ──► Gemini API    │
│   │        (prompt + JSON schema → Extraction)            │
│   └─► InvoiceCheckService (orchestrates the checks)       │
│          ├─► ValidationService   (arithmetic/VAT/dates)   │
│          ├─► DuplicateService ─► InvoiceStore ─► MongoDB  │
│          │        uses Normalizer                         │
│          └─► StatusService       (checks → status)        │
│ GlobalExceptionHandler  (errors → JSON {error})           │
└───────────────────────────────────────────────────────────┘
```

## 4. Request flows

**A. Extract (upload)**
`POST /api/invoices/extract` → FileGuard → ExtractionService (Gemini) → InvoiceCheckService → response `InvoiceResult` {extraction, checks, duplicates, status}. **Nothing is saved.**

**B. Re-check after clerk edits**
`POST /api/invoices/validate` (edited `Extraction` JSON) → InvoiceCheckService → `InvoiceResult`. **No AI call. Nothing is saved.**

**C. Confirm**
`POST /api/invoices/confirm` → re-runs InvoiceCheckService on the server (never trusts the status the browser sends) → applies the confirm rules (BACKEND_SPEC §6) → saves to MongoDB → `201`. Only confirmed invoices count in later duplicate checks.

**D. History**
`GET /api/invoices` → the 50 most recently confirmed invoices.

## 5. Project structure (exact)

```
/ (repo root)
├── CLAUDE.md
├── README.md
├── pom.xml
├── mvnw, mvnw.cmd, .mvn/            (Maven Wrapper, generated)
├── Dockerfile
├── .dockerignore
├── .gitignore
├── .env.example
├── docs/
├── samples/
│   ├── source/      HTML sources for the test invoices
│   ├── files/       generated PDFs/PNGs that get uploaded
│   ├── expected/    ground-truth JSON per sample (hand-written)
│   └── results/     real API responses saved during verification
└── src/
    ├── main/java/com/invoicechecker/
    │   ├── InvoiceCheckerApplication.java
    │   ├── config/      AppProperties.java, HttpClientConfig.java
    │   ├── controller/  InvoiceController.java, GlobalExceptionHandler.java
    │   ├── model/       Extraction.java, Field.java, LineItem.java, Confidence.java,
    │   │                DocumentType.java, Check.java, Severity.java, Status.java,
    │   │                DuplicateMatch.java, InvoiceResult.java, ConfirmRequest.java,
    │   │                ConfirmedInvoice.java
    │   ├── ai/          GeminiClient.java, ExtractionService.java, ExtractionPrompt.java,
    │   │                ExtractionSchema.java, AiException.java, AiRateLimitException.java
    │   ├── check/       ValidationService.java, DuplicateService.java, StatusService.java,
    │   │                InvoiceCheckService.java, Normalizer.java, Money.java, DateParsing.java
    │   ├── store/       InvoiceStore.java (interface), MongoInvoiceStore.java,
    │   │                ConfirmedInvoiceRepository.java
    │   └── web/         FileGuard.java, BadRequestException.java
    ├── main/resources/
    │   ├── application.properties
    │   └── static/      index.html, app.js, style.css
    └── test/java/com/invoicechecker/
        ├── check/       NormalizerTest, ValidationServiceTest, StatusServiceTest,
        │                DuplicateServiceTest, DateParsingTest
        ├── store/       InMemoryInvoiceStore.java   (test-only fake)
        ├── web/         FileGuardTest
        └── controller/  InvoiceControllerTest       (@WebMvcTest, AI and store mocked)
```

## 6. Configuration

`src/main/resources/application.properties`:

```properties
spring.application.name=invoice-checker
server.port=${PORT:8080}

# Load local secrets from .env (git-ignored). On Render, real env vars are used instead.
spring.config.import=optional:file:.env[.properties]

spring.servlet.multipart.max-file-size=10MB
spring.servlet.multipart.max-request-size=10MB

app.gemini.api-key=${GEMINI_API_KEY:}
app.gemini.model=${GEMINI_MODEL:gemini-2.5-flash}
app.gemini.base-url=https://generativelanguage.googleapis.com/v1beta
app.gemini.timeout-seconds=90

app.high-value-threshold=10000.00
app.duplicate-window-days=365
app.money-tolerance=0.02

# Added in phase 4. No default on purpose: the app must refuse to start without MONGODB_URI.
spring.data.mongodb.uri=${MONGODB_URI}
spring.data.mongodb.database=${MONGODB_DB:invoice_checker}
spring.data.mongodb.auto-index-creation=true
```

**Spring Boot version notes.** Use whatever stable version start.spring.io gives by default, then check:
- On **Spring Boot 4.x**, the Mongo connection properties are `spring.mongodb.uri` / `spring.mongodb.database` (not `spring.data.mongodb.*`). Jackson 3 uses the package `tools.jackson.databind` instead of `com.fasterxml.jackson.databind`. Check the generated project and the official docs, and log the version used in the Deviations log.
- On **Spring Boot 3.4+**, use `@MockitoBean` in tests. Below 3.4, use `@MockBean`.

`.env.example` (committed, with no real values):
```
GEMINI_API_KEY=your-gemini-key-here
GEMINI_MODEL=gemini-2.5-flash
MONGODB_URI=mongodb+srv://USER:PASSWORD@CLUSTER.mongodb.net/?retryWrites=true&w=majority
MONGODB_DB=invoice_checker
```

`.gitignore` must include: `.env`, `target/`, `.idea/`, `*.iml`, `.vscode/`, `samples/files/*.tmp`.

If `GEMINI_API_KEY` is empty, the app still starts. `/extract` then returns `503 {"error":"AI is not configured: set GEMINI_API_KEY"}`.

## 7. Security and privacy

- The API key lives on the server only. It's sent to Gemini in the `x-goog-api-key` header, never in a URL and never to the browser.
- Uploaded files are processed in memory and **never written to disk or the database**.
- Logs contain only file name, size, MIME type, timings and status. **Never log invoice contents or AI responses.**
- Frontend: all invoice data is rendered with `textContent` or `input.value`, **never `innerHTML`**, because invoice text is untrusted (XSS).
- The server re-runs every check on `/validate` and `/confirm`. It never trusts a status or checks sent by the browser.
- Known limit (for the README): the Gemini free tier may use submitted content to improve Google's products. Use only fake invoices.

## 8. Deployment (phase 7)

**Dockerfile** (multi-stage):
```dockerfile
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
COPY src ./src
RUN mvn -q -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/target/*.jar app.jar
ENV JAVA_OPTS="-Xmx350m"
EXPOSE 8080
CMD ["sh", "-c", "java $JAVA_OPTS -jar app.jar"]
```
`.dockerignore`: `target`, `.env`, `samples`, `docs`, `.git`.

**Steps the user does** (the agent writes these as instructions; it cannot do them):
1. MongoDB Atlas → create a free M0 cluster → Database Access: create a user → Network Access: allow `0.0.0.0/0` → copy the connection string.
2. Push the repo to GitHub (the user does this).
3. Render → New → Web Service → connect the repo → Runtime: Docker → Instance: Free.
4. Environment variables: `GEMINI_API_KEY`, `GEMINI_MODEL`, `MONGODB_URI`, `MONGODB_DB`.
5. Deploy. Free instances sleep after about 15 minutes idle, so the first request after that takes about a minute. The UI tells the clerk this.
