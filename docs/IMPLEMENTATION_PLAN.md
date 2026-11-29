# Implementation Plan

**Roles:** the senior developer wrote this spec. The implementer (an AI agent) builds, runs and tests. **The user does all git commits.** The implementer never runs git write commands (see `CLAUDE.md`).

**How to work:** do one phase at a time. Each phase ends with:
1. `.\mvnw.cmd -q test` passes (from phase 1 onward)
2. the phase's acceptance checks done, with real output shown
3. the checklist below ticked
4. a report to the user: what was built, the commands and their output, files changed, a suggested commit message
5. **stop and wait** for the user to say "next phase"

Read first: [ARCHITECTURE.md](ARCHITECTURE.md), [BACKEND_SPEC.md](BACKEND_SPEC.md), [FRONTEND_SPEC.md](FRONTEND_SPEC.md), [TEST_DATA_SPEC.md](TEST_DATA_SPEC.md).

---

## Before starting (the user does these; the implementer reminds them)
- [ ] Install Git from https://git-scm.com (needed only for the user's commits)
- [ ] Get a Gemini API key at https://aistudio.google.com → create `.env` from `.env.example` (needed from phase 2)
- [ ] Create a MongoDB Atlas M0 free cluster and put its connection string in `.env` (needed from phase 4)
- [ ] GitHub and Render accounts (needed in phase 7)

---

## Phase 1: Project skeleton (~30 min)
**Tasks**
1. Generate the project into a temp folder and copy it into the repo root. **Do not overwrite `README.md`, `CLAUDE.md` or `docs/`.**
   ```powershell
   $tmp = Join-Path $env:TEMP "ic-gen"; New-Item -ItemType Directory -Force $tmp | Out-Null
   curl.exe -sL "https://start.spring.io/starter.zip?type=maven-project&language=java&javaVersion=21&groupId=com.invoicechecker&artifactId=invoice-checker&name=invoice-checker&packageName=com.invoicechecker&dependencies=web,validation" -o "$tmp\ic.zip"
   tar.exe -xf "$tmp\ic.zip" -C $tmp
   ```
   Then copy `pom.xml`, `mvnw`, `mvnw.cmd`, `.mvn/` and `src/` into the repo root. Skip `HELP.md`, and merge the generated `.gitignore` with the entries in ARCHITECTURE §6. Record the Spring Boot version in the Deviations log.
2. Delete the generated `*ApplicationTests.java`.
3. Write `application.properties` (ARCHITECTURE §6, **without** the Mongo lines yet), `.env.example`, `.gitignore`.
4. Add `GET /api/health` and a `Clock` bean.
5. Add a placeholder `static/index.html` with the title "Invoice Checker", plus empty `style.css` and `app.js`.

**Acceptance**
- `.\mvnw.cmd -q test` → BUILD SUCCESS
- App starts (background); `curl.exe -s http://localhost:8080/api/health` → `{"status":"ok"}`; `http://localhost:8080/` returns the HTML. Stop the app afterwards.

## Phase 2: AI extraction (~1 h)
**Tasks:** model records (BACKEND §1), `FileGuard`, `GeminiClient`, `ExtractionSchema` (as a JSON resource), `ExtractionPrompt`, `ExtractionService` (with the cleanup in §1.4), the AI exceptions, `GlobalExceptionHandler`, and `POST /api/invoices/extract` returning an `InvoiceResult` with empty checks and status READY for now. Tests: `FileGuardTest`.

**Acceptance**
- Tests pass.
- Make **one** quick sample (a simple HTML invoice → PDF via Edge, see TEST_DATA_SPEC §1) and `curl.exe -F "file=@..." http://localhost:8080/api/invoices/extract` returns sensible JSON. Show the output.
- Uploading a `.txt` file returns 400. With an empty key, extract returns 503.
- If the default model name 404s, check https://ai.google.dev/gemini-api/docs/models for the current free-tier Flash model, ask the user, and log it.

## Phase 3: Validation and status (~1–1.5 h)
**Tasks:** `Money`, `DateParsing`, `ValidationService` (all rules 1–24), `StatusService`, `InvoiceCheckService` (no duplicates yet), `POST /api/invoices/validate`. Wire the checks and status into `/extract`. Tests: `MoneyTest`, `DateParsingTest`, `ValidationServiceTest`, `StatusServiceTest`, plus the extract/validate parts of `InvoiceControllerTest`.

**Acceptance**
- Tests pass and every rule has at least one test.
- `/validate` with a hand-written JSON where the totals don't add up → BLOCKED with TOTAL_MISMATCH (show the curl output).

## Phase 4: Database, duplicates and confirm (~1 h)
**Tasks:** add `spring-boot-starter-data-mongodb` to `pom.xml`, the Mongo lines in `application.properties`, `ConfirmedInvoice`, `ConfirmedInvoiceRepository`, `InvoiceStore` + `MongoInvoiceStore`, `Normalizer`, `DuplicateService`, wired into `InvoiceCheckService`, `POST /confirm` with the rules in BACKEND §6, and `GET /api/invoices`. Tests: `NormalizerTest`, `DuplicateServiceTest` (with the test-only `InMemoryInvoiceStore`), and the confirm cases in `InvoiceControllerTest`.

**Acceptance**
- Tests pass (no test touches the real Atlas).
- With the real Atlas: confirm sample 01, then run `/validate` with the same extraction but `invoiceNumber` changed to `42` → BLOCKED with DUPLICATE_EXACT. `GET /api/invoices` lists 1 record. Afterwards, tell the user how to clear test records in the Atlas UI (Browse Collections → delete).

## Phase 5: Frontend (~1.5 h)
**Tasks:** build `index.html`, `style.css` and `app.js` exactly as in FRONTEND_SPEC.

**Acceptance (the implementer checks it by running the app)**
- `grep` for `innerHTML` in `app.js` → no matches that use data.
- Manual flow in a browser, described step by step in the report: upload → preview shows → result renders → edit a value → "Re-check" needed → confirm READY → history updates → upload the duplicate → BLOCKED → override with a reason works → non-overridable block can't be confirmed.
- If the implementer can't open a browser, give the user a short click-through script to test it themselves and say so plainly.

## Phase 6: Test invoices and verification (~1 h)
**Tasks:** create all 10 samples, their expected JSON, and run them as in TEST_DATA_SPEC §3. Save the responses to `samples/results/`. Fill in `docs/VERIFICATION_LOG.md` with the real results. Any bug found → fix it with a test → re-run → note it in the log ("what went wrong / fix applied").

**Acceptance:** every row of the verification log is filled with real data, and the "What the tool got wrong" section is honest and specific.

## Phase 7: Deploy (~30 min, the user does the account steps)
**Tasks:** `Dockerfile` and `.dockerignore` (ARCHITECTURE §8). Write step-by-step Render + Atlas instructions for the user. The user pushes and deploys. Once there's a URL, the implementer runs `curl.exe` against `/api/health` and one extract on the live URL.

**Acceptance:** the live URL works; the health check and one sample give the same result as locally.

## Phase 8: Docs final pass (~30 min)
**Tasks:** fill every `<placeholder>` in `README.md` (stack, run commands, test commands, structure, results summary, live link, how AI tools were used: be honest that a coding agent built it from a senior-written spec and the user reviewed it). Add to "known limits": the Gemini free-tier data use, Render cold starts, self-reported AI confidence, one invoice per file, no login, no PO or supplier master matching. Make sure `docs/QUESTIONS_AND_ASSUMPTIONS.md` matches what was built. Remind the user to record the 3–5 min demo video (the script is in the README's Demo section).

**Acceptance:** `Select-String -Path README.md,docs\*.md -Pattern '<[^>!]*>'` shows no leftover placeholders (ignore code blocks).

---

## Progress checklist
- [x] Phase 1: skeleton
- [x] Phase 2: AI extraction
- [x] Phase 3: validation and status
- [x] Phase 4: database, duplicates and confirm
- [x] Phase 5: frontend
- [x] Phase 6: test invoices and verification log
- [x] Phase 7: deploy
- [x] Phase 8: docs final pass

## Deviations log
Record every agreed change from the spec here: date, what changed, why, and who approved it.

| Date | Change | Reason | Approved by |
|---|---|---|---|
| 2026-11-29 | Spring Boot version is **4.2.0** (start.spring.io default; Maven wrapper 3.3.4, Maven 3.10.2). Boot 4 generates `spring-boot-starter-webmvc` (instead of `-web`) plus `spring-boot-starter-validation-test` / `spring-boot-starter-webmvc-test` test starters. As ARCHITECTURE §6 anticipates: Mongo props will be `spring.mongodb.*` (phase 4), Jackson 3 package `tools.jackson.databind` (phase 2), tests use `@MockitoBean`. | Recording the generated version, as Phase 1 task 1 requires | Spec (Phase 1 task 1) |
| 2026-11-29 | Default Gemini model changed from `gemini-2.5-flash` to `gemini-3.8-flash` (in `application.properties` and `.env.example`). | `gemini-2.5-flash` returns HTTP 404 "no longer available to new users" for this key; Google's models page lists `gemini-3.8-flash` as the current stable Flash model, free tier, with PDF/image input and structured output. 2.5 Flash also auto-routes to 3.5 Flash-Lite from 1 Dec 2026. | User |
| 2026-11-29 | Default Gemini model changed again, from `gemini-3.8-flash` to **`gemini-3.5-flash-lite`** (superseding the row above). | `gemini-3.8-flash` and `gemini-3.6-flash` returned HTTP 503 "high demand" on every call for ~15 minutes, even for a one-word text prompt. User asked to switch to a lite model ("3.6 lite"); no 3.6 lite exists for this key, so the closest stable lite model, `gemini-3.5-flash-lite`, was used. It answered sample 01 correctly in ~5 s. Can be switched back with `GEMINI_MODEL` alone, no code change. | User |
| 2026-11-29 | Added `spring.jackson.deserialization.fail-on-null-for-primitives=false` to `application.properties`. | Jackson 3 (Boot 4) enables `FAIL_ON_NULL_FOR_PRIMITIVES` by default, so `/validate` returned 400 for JSON that omits `edited` / `multipleInvoices` ("Cannot map `null` into type `boolean`"). The line restores the Jackson 2 behaviour the spec assumes (missing = false). | User |
| 2026-11-29 | Mongo connection properties are `spring.mongodb.uri` / `spring.mongodb.database` (not `spring.data.mongodb.*`); `spring.data.mongodb.auto-index-creation=true` keeps its name. Mongo driver 5.13.0, Spring Data MongoDB 5.2.0. | Spring Boot 4.x renamed them, as ARCHITECTURE §6 anticipates; names confirmed from the Boot 4.2.0 configuration metadata. | Spec (ARCHITECTURE §6) |
| 2026-11-30 | **Approve / Disapprove decision.** The clerk now chooses Approve or Disapprove on every invoice. New `POST /api/invoices/disapprove` (`DisapproveRequest`: extraction, fileName, reason ≥ 10 characters; always allowed, 400 otherwise); it re-runs the checks and saves the record with `decision = DISAPPROVED` and `disapprovalReason`. `ConfirmedInvoice` gains `decision` (`APPROVED`/`DISAPPROVED`; null on older records = approved) and `disapprovalReason`; `/confirm` saves `APPROVED`. Duplicate checks ignore disapproved records for blocking; a later upload matching one by rules 1–3 gets `PREVIOUSLY_DISAPPROVED` (REVIEW) with the earlier reason. Approve still follows the §6 rules (hard blocks stay fix-first). Duplicate messages now say "approved" instead of "confirmed". | User asked that the final call be the clerk's, with an explicit Disapprove next to Approve; user chose "record it with a reason" and "keep fix-first for hard blocks". | User |
| 2026-11-30 | **UI redesign** beyond FRONTEND_SPEC's plain layout: dark top bar, document pane that stays in view, large status banner, grouped problem rows with counts, ledger-style totals, a decision bar that stays visible with Approve / Disapprove, an "Approved"/"Disapproved" stamp on decision, and decision badges plus a summary in history. Still plain HTML/CSS/JS, no CDN or web fonts (Bahnschrift with system fallbacks), DOM built with `textContent` only, status colours unchanged, keyboard focus and reduced motion respected. | User asked for a much more polished UI. | User |
| 2026-11-29 | Rule 24 `AI_NOTE` severity changed from INFO to **REVIEW**. | Phase 6 verification: on the phone photo (03) and the handwritten invoice (07) Gemini rated every field HIGH confidence, so LOW_CONFIDENCE never fired and both came out READY (spec expects REVIEW). For 07 the AI's note "Invoice details are handwritten." was the only signal. Known remaining gap: 03 had no AI note, so it still comes out READY. | User |
| 2026-11-29 | `GlobalExceptionHandler` catch-all: exceptions that carry their own 4xx status (Spring `ErrorResponse`, e.g. 404 not found, 405 method not allowed) keep that status, as `{"error": "<reason phrase>"}`, with no stack trace logged. All other exceptions are still 500. | Literal spec turned a missing static file (the browser's automatic `/favicon.ico`) into HTTP 500 with a logged stack trace. | User |
