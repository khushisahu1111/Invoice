# The Invoice That Almost Got Paid: khushisahu1111

> An AI-assisted invoice reader for a city council accounts team. It pulls out the fields, checks them, and tells the clerk which invoices are safe to approve and which need a person to look.

**Live demo:** https://invoice-6tse.onrender.com (free hosting: the first request after about 15 minutes idle can take up to a minute)
**Demo video (3–5 min):** (video to be added)
**Other notes:** [Questions & Assumptions](docs/QUESTIONS_AND_ASSUMPTIONS.md) · [Verification Log](docs/VERIFICATION_LOG.md)

---

## The problem, in my words

The council's accounts team gets hundreds of supplier invoices every week as PDFs and scans. Clerks retype each one into the payment system. Retyping leads to errors, and last month one invoice was **paid twice**.

So the real problem is **trust**, and extraction is only part of it. Pulling text out of a PDF is the easy part. The hard parts are:

1. **Knowing when the AI is wrong.** A model that reads an invoice confidently but incorrectly is worse than no model. The tool has to show the clerk *where* each value came from and *how sure* it is.
2. **Catching errors the invoice itself contains.** Totals that don't add up, VAT at the wrong rate, a due date before the invoice date.
3. **Stopping duplicates.** The incident that started this. The same invoice can arrive twice: re-sent by the supplier, scanned and emailed, or with a slightly different number (`INV-0042` vs `42`).
4. **Keeping a human in control.** The tool recommends and the clerk decides. Nothing is paid automatically.

The goal is a tool that takes the retyping off the clerk and points them to the few invoices that need careful attention.

---

## Questions I asked (and the answers), and questions I'd still ask

I couldn't reach the council during this challenge, so I had no real answers. The full list, with the assumption I made for each, is in [docs/QUESTIONS_AND_ASSUMPTIONS.md](docs/QUESTIONS_AND_ASSUMPTIONS.md). These are the most important:

| # | Question | Why it matters | Answer / what I assumed |
|---|----------|----------------|-------------------------|
| 1 | How did last month's double payment happen: same file twice, a re-sent invoice, or a different invoice number? | Decides how "fuzzy" duplicate detection must be | *Unanswered.* I assumed all three, so I match on normalised invoice number + vendor, and also on vendor + amount + date |
| 2 | Can invoice data be sent to a third-party AI provider? Does it have to stay in the UK/EU? | GDPR, council data policy, supplier bank details | *Unanswered.* For the prototype I used made-up invoices and public open-source sample invoices only, because the free Gemini tier may use submitted content to improve Google's products. Real use would need a paid tier or a provider that doesn't train on or keep the data. Uploaded files are never stored; only confirmed invoices' key fields are kept |
| 3 | Which fields does the payment system actually need, and in what format? | Defines "done" for extraction and the export format | *Unanswered.* I assumed the fields in the brief, with a JSON download per invoice |
| 4 | Do invoices have to match a purchase order? Is there a supplier master list? | Matching against known data is the strongest check there is | *Unanswered.* I assumed no access. The PO number is extracted, but nothing is matched against POs or a supplier list |
| 5 | What should "safe to approve" mean? Is there a value threshold that always needs a second person? | Sets the rules for each status | *Unanswered.* I made my own rules (see Assumptions), with £10,000 as the second-approver threshold |
| 6 | What do the worst scans look like: handwritten, photographed on a phone, faxed? | Sets the accuracy you can expect | *Unanswered.* I tested messy samples I made myself |

---

## Assumptions I made

- **Location and tax:** a UK council, but suppliers can invoice from anywhere. The tool works out the supplier country and currency itself and checks that country's tax rules. Examples: UK VAT 20/5/0%, Indian GST (CGST + SGST or IGST, the GSTIN check digit, the GST 2.0 rates from 22 Sep 2025), EU VAT rates and VAT-number formats, Australian GST (ABN check digit), and Japanese consumption tax. US sales tax arithmetic is checked, but not the rate, because it varies by state and city. A foreign currency is flagged only when a home currency is set (`HOME_CURRENCY`).
- **The AI explains, the clerk decides:** after the checks, a second AI call writes a plain-English explanation of what was found and what to check. It is told never to recommend approve or reject.
- **Human in the loop:** the tool never approves or pays. It gives each invoice one of three statuses:
  - 🟢 **Ready to approve**: required fields found with high confidence, every arithmetic check passes, no duplicate found, and the AI raised no concerns.
  - 🟡 **Needs review**: a field the AI wasn't sure about, a line that doesn't multiply out, an unusual tax rate for the country, a tax number with a bad format or check digit, an ambiguous date, a note from the AI (e.g. "values are handwritten", "notice of changed bank details", "text addressed to automated systems"), a total over the high-value amount for its currency (£10,000, €11,500, $13,000, ₹11,00,000, ...), or a possible duplicate (same supplier and amount, different date). The problem fields are highlighted. The clerk must tick "I have checked the highlighted fields" to confirm.
  - 🔴 **Blocked**: a likely or exact duplicate, totals off by more than 0.02 after allowing for printed discounts, charges, rounding and tax-inclusive prices, a missing invoice number / vendor / date / total, an unreadable amount or date, a credit note, two or more different invoice numbers in one file, or not an invoice at all (a letter, receipt, quote or pro forma). Duplicates, total errors and credit notes can be overridden with a written reason. The others can't be confirmed until fixed.
- **Duplicate memory:** a small MongoDB Atlas database of the clerk's decisions stands in for the payment system's history. Only approved invoices count as duplicates later. Re-uploading a disapproved invoice shows a 🟡 "disapproved before" warning with the earlier reason.
- **Volume:** hundreds a week means a few per minute at peak. Real-time processing of one invoice at a time is fine.
- **One invoice per file.** A multi-page invoice with its header repeated on every page is one invoice. A file with two or more different invoice numbers is blocked, not split.
- **Credit notes** are detected and flagged, not processed as invoices.
- **No login** in this prototype. A real deployment would sit behind the council's SSO.
- **Data retention:** uploaded files are processed in memory and never written to disk or the database. For each decision (approve or disapprove) the tool keeps the vendor, invoice number, date, total, currency, the tool's status, check codes, the clerk's reason and the file name, which is what duplicate checks and the history need.

The full reasoning is in [docs/QUESTIONS_AND_ASSUMPTIONS.md](docs/QUESTIONS_AND_ASSUMPTIONS.md).

---

## What I built and how to run it

### Overview

```
Upload (PDF / PNG / JPG / WEBP, up to 10 MB)
      │
      ▼
AI extraction  ──►  structured JSON + per-field confidence + source text
                     (country, currency, tax lines, discounts, charges, rounding)
      │
      ▼
Deterministic validation (code, not AI)
  • country from the AI, the tax-number prefix or the currency
  • line math (qty × price − line discount), lines sum to subtotal
  • subtotal − discount + charges + tax ± rounding = total (±0.02),
    or the tax-inclusive version
  • tax lines add up; CGST = SGST; IGST vs CGST/SGST not mixed
  • tax rate is valid for the country and date; tax number format + check digit
  • dates parse (month-first for US), due date ≥ invoice date, not in the future
  • ambiguous day/month dates flagged; required fields present
      │
      ▼
Duplicate check against previously approved invoices
      │
      ▼
AI explanation (second call, text only): what was found and what to check,
never a recommendation
      │
      ▼
Review screen: fields, warnings, status (🟢 / 🟡 / 🔴), clerk can edit & re-check
      │
      ▼
The clerk decides: Approve or Disapprove (with a reason)
      │
      ▼
Decisions saved: approved invoices are checked against for duplicates,
disapproved ones raise a "disapproved before" warning · JSON download
```

### Key design choices

| Choice | Why |
|--------|-----|
| **The AI extracts, plain code validates** | Language models are good at reading messy layouts and unreliable at arithmetic. Every check that can be done in plain code is done in plain code, so the checks are predictable and testable. |
| **Structured output with a strict schema** | The model must return valid JSON matching a schema. Missing values are `null`, never guessed. The prompt explicitly forbids inventing values and tells the model to ignore instructions written inside the document. |
| **Per-field confidence + source snippet** | The clerk sees the text on the invoice that each value came from, next to a preview of the document, so checking takes seconds. |
| **Duplicate check uses normalised keys** | `INV-0042`, `inv 42` and `0042` all normalise to `42`, and "ACME Ltd" / "Acme Limited" to `acme`. Matching also falls back to vendor + total + date in case the invoice number differs. |
| **Statuses are rule-based, not AI-judged** | "Safe to approve" has to be explainable. Each status lists the exact reasons behind it. |
| **The server re-checks everything** | Confirming re-runs every check on the server. The browser's claimed status is never trusted. |
| **The clerk can correct any field** | An edited field is marked "Edited". Confirm stays disabled until the clerk presses Re-check, which re-runs every check on the corrected values. |
| **The clerk makes the final call** | Every invoice ends with the clerk choosing **Approve** or **Disapprove**. A disapproval needs a reason and is kept in the history. Approving follows the status rules: 🟡 needs the "I have checked" box, 🔴 needs a written override reason, and hard blocks (not an invoice, missing total, ...) must be fixed first. |
| **The explanation explains, it doesn't decide** | The explanation call gets only the extracted facts and the rule results, not the file. Its prompt forbids recommending approve or reject and tells it to ignore instructions found in the data. If it fails, the checks still show. |
| **Tax rules are data, not AI** | Rates per country (date-aware for India's GST 2.0) and check-digit algorithms (GSTIN mod 36, ABN mod 89) are plain Java in `TaxRules`, with tests. A country without rules still gets every arithmetic check. |
| **Nothing is auto-approved** | The tool sorts invoices for review. It doesn't make payment decisions. |

### Tech stack

- **Frontend:** plain HTML, CSS and JavaScript (no framework, no build step), served by the backend. All invoice text is rendered with `textContent`, never as HTML. The design looks like a document-verification lab: a guilloché pattern, a holographic seal, a verification pipeline, a scanning line over the document while the AI reads it, and a stamp on decision. The Sora, Manrope and JetBrains Mono fonts (SIL Open Font License) are bundled in `static/fonts/`, with no CDN. Animations switch off for users who prefer reduced motion.
- **Backend:** Java 21, Spring Boot 4.2, Maven wrapper (no Maven install needed)
- **AI model:** Google Gemini `gemini-3.5-flash-lite` through the REST `generateContent` API with a JSON response schema. Chosen because it reads PDFs and images directly, without a separate OCR step, and has a free tier. The model is a setting (`GEMINI_MODEL`). The planned `gemini-2.5-flash` had been retired for new users, and the 3.x Flash models were overloaded when I built this.
- **Storage:** MongoDB Atlas (free M0 cluster) for confirmed invoices and duplicate detection
- **Hosting:** Render free web service, built from the `Dockerfile`

### Run it locally

You need **JDK 21**, a **Gemini API key** (free from https://aistudio.google.com) and a **MongoDB Atlas connection string** (a free M0 cluster is enough).

```powershell
# 1. Clone
git clone https://github.com/khushisahu1111/Invoice.git
cd Invoice

# 2. Configure (macOS/Linux: cp .env.example .env)
Copy-Item .env.example .env
# then edit .env and set:
#   GEMINI_API_KEY=...        your Gemini key
#   GEMINI_MODEL=gemini-3.5-flash-lite
#   MONGODB_URI=mongodb+srv://USER:PASSWORD@CLUSTER.mongodb.net/
#   MONGODB_DB=invoice_checker

# 3. Start (macOS/Linux: ./mvnw spring-boot:run)
.\mvnw.cmd spring-boot:run

# 4. Open
# http://localhost:8080
```

The app refuses to start without `MONGODB_URI`. Without `GEMINI_API_KEY` it starts, but uploads return *"AI is not configured: set GEMINI_API_KEY"*. `.env` is git-ignored. On Render the same four values are set as environment variables.

### Run the tests

```powershell
.\mvnw.cmd test        # macOS/Linux: ./mvnw test
```

299 unit and API tests. They need no API key and no database, because the AI and the store are mocked. I checked this on a clean copy with no `.env`.

Sample invoices for testing are in [`samples/`](samples/).

### Project structure

```
├── src/main/java/com/invoicechecker/
│   ├── ai/           Gemini REST client, extraction + explanation prompts and schemas, clean-up of the AI's answer
│   ├── check/        validation rules, per-country tax rules, money parsing, duplicate matching, normaliser, status, confirm rules
│   ├── controller/   REST API (/api/invoices/...) and error handling
│   ├── model/        data records (Extraction, Field, Check, InvoiceResult, ConfirmedInvoice, ...)
│   ├── store/        MongoDB store for confirmed invoices
│   ├── web/          upload checks (file type detected from the file's bytes)
│   └── config/       settings and the HTTP client
├── src/main/resources/
│   ├── application.properties, extraction-schema.json, explanation-schema.json
│   └── static/       index.html, app.js, style.css (the whole UI), fonts/
├── src/test/java/    299 unit and API tests
├── samples/          26 made-up invoices (HTML sources, PDF/PNG files, expected values, results)
│   └── real/         7 real public sample invoices from open-source projects (MIT), used for the demo
├── docs/             specification, questions & assumptions, verification log
├── Dockerfile        used by Render
└── README.md
```

---

## How I checked it works

I tested **26 made-up invoices** (each with the correct values written down before any run) and **7 real public sample invoices** from open-source projects. The full results, including everything the tool got wrong, are in [docs/VERIFICATION_LOG.md](docs/VERIFICATION_LOG.md).

**How I checked:**

1. **Ground truth by hand.** For each made-up invoice I wrote down the correct values before running the tool, then compared field by field. Each real invoice was checked by hand against the document.
2. **Unit tests** for the parts written in plain code: total and discount reconciliation, tax rates per country, GSTIN/ABN check digits, money parsing in several formats, date logic, invoice-number normalisation and duplicate matching, status rules, the approve/disapprove rules, the explanation prompt and the API (299 tests).
3. **Deliberately broken invoices.** An invoice whose line items don't add up to the subtotal, the same invoice re-sent with its number changed from `INV-0042` to `42` and "Ltd" changed to "Limited", and a GSTIN with a wrong check digit.
4. **Adversarial inputs.** A letter, a credit note, a pro forma, two invoices in one PDF, a skewed and blurred scan, a phone photo with a coffee ring, handwritten amounts, dates like `03/04/2026`, a "we've changed our bank details" notice, and hidden text telling the AI to approve the invoice and change the total.
5. **International layouts.** Indian CGST + SGST and IGST with round-off, US sales tax with month-first dates, German 7% + 19% with `1.234,56` amounts, EU reverse charge, Australian tax-inclusive prices, Japanese yen, discounts, shipping, and a balance due after a deposit.
6. **The real browser UI**, driven end to end in headless Edge: a 🟢 approval, a 🟡 approval with the checkbox, a duplicate override with a reason, correcting a field then pressing Re-check, a disapproval with a reason, and re-uploading a disapproved invoice (18 / 18 steps pass).

**Summary of results (final run, 30 Nov 2026):**

| Metric | Result |
|--------|--------|
| Invoices tested | 26 made-up + 7 real public ones |
| Fields extracted correctly (made-up set) | 372 / 376 header fields and **114 / 114** line items |
| Statuses correct (made-up set) | 25 / 26 |
| Real invoices handled correctly | 7 / 7 after two fixes found on them (a "Disc.%" column, VAT rows read as lines) |
| Errors the validator caught | every planted problem: totals that don't add up, the renumbered duplicate, credit note, letter, pro forma, two invoices in one file, bad GSTIN check digit, ambiguous dates, bank-detail change, hidden AI instructions |
| Times it showed 🟢 when it should not have | 1: the phone photo, where every value was right but my rules expected 🟡. **0 times 🟢 with a wrong value.** |

**What it got wrong:**
- The AI rated a handwritten invoice and a phone photo HIGH confidence on every field, so both first came out 🟢. I made the AI's own notes count as 🟡, which fixed the handwritten one. The phone photo still comes out 🟢 (all its values were correct), and that's an open limit.
- In the international round, testing found six bugs: a rounded unit price, a European-number misread, a 2-page invoice counted as two, discounts shown as price differences, a "Disc.%" column read as money, and VAT rows read as line items. Each one was fixed with a test (see the log).

---

## Known limits

- **Gemini free tier and data use:** Google may use content sent to the free tier to improve its products. Only made-up invoices and public sample invoices were used. Real invoices would need a paid tier or a provider with no-training terms, and a DPIA.
- **AI confidence is self-reported and not reliable.** In testing, Gemini gave HIGH confidence to handwriting and a phone photo. A photo with no AI note can come out 🟢. The arithmetic and duplicate checks don't depend on it, but "the AI wasn't sure" only fires when the AI admits it.
- **Results can vary between runs.** The same scan gave its VAT number without the "GB" prefix in 2 of 3 reads, even at temperature 0.
- **Render cold starts:** the free instance sleeps after about 15 minutes idle, and the first request can take up to a minute. The upload screen tells the clerk this.
- **Long documents are slow:** a 2-page, 28-line invoice took 56 s against a 90 s AI timeout (adjustable with `app.gemini.timeout-seconds`).
- **One invoice per file:** files with several invoices are blocked, not split.
- **No login, roles or audit trail.**
- **No purchase-order or supplier-master matching.** A changed-bank-details notice is flagged only when the AI notices it on the invoice. Nothing is compared with bank details on file.
- **Tax rules cover a fixed list of countries.** Others get the arithmetic checks only. US sales tax rates and Indian HSN/SAC rates per item are not checked. VAT numbers are checked for format and check digit, not against VIES or the GST portal.
- **No currency conversion:** the high-value check uses a set amount per currency, not live exchange rates.
- **The explanation is a second AI call:** it adds a few seconds and can fail on its own. If it does, the checks are still shown.
- **The database is reachable from any IP address** (needed for Render's free tier), so the database password is the only protection.
- **If the database is unreachable,** uploads fail with a generic "Something went wrong", because duplicate checks need it. This fails safe: nothing is shown as 🟢.
- **Export is a JSON download per invoice.** There is no CSV or direct payment-system export.

---

## How I used AI tools

- **Specification:** the design in [`docs/`](docs/) (architecture, API, validation rules, duplicate logic, UI and test plan) was written first, in a separate AI chat playing the role of a senior developer.
- **Implementation: Claude Code (coding agent)** built the app from that specification, one phase at a time. It worked under the rules in [`CLAUDE.md`](CLAUDE.md): run the build and tests every phase, report real output, never commit, and stop and ask before changing anything in the spec. I reviewed each phase's report and made every commit myself. Every agreed change from the spec is recorded in the *Deviations log* in [`docs/IMPLEMENTATION_PLAN.md`](docs/IMPLEMENTATION_PLAN.md).
- **Inside the product:** Google Gemini (`gemini-3.5-flash-lite`) is the extraction engine. It only reads the invoice and never decides anything.
- **AI for test data:** the coding agent wrote the 26 test invoices as HTML/CSS and turned them into PDFs and PNGs with headless Edge. All names, addresses and tax numbers are made up. The expected values were written alongside the HTML, before any run. The demo uses only real public sample invoices from open-source projects (see the Demo section).
- **Where I didn't trust AI:** arithmetic, duplicate logic and status rules are plain Java with unit tests, because they have to be predictable. The server re-runs every check before saving.
- **Problems caught along the way:**
  - The spec's model (`gemini-2.5-flash`) returned 404 "no longer available to new users"; the newer Flash models were overloaded. I switched to `gemini-3.5-flash-lite`.
  - Spring Boot 4 comes with Jackson 3, which rejects JSON missing a true/false field. A controller test caught `/validate` returning 400; one config line fixed it.
  - The catch-all error handler turned "file not found" (e.g. the browser's `/favicon.ico` request) into a 500 error. Spotted by testing, now a proper 404.
  - The AI's confidence didn't drop on handwriting (see above). Found by the verification run, so AI notes now trigger 🟡.
  - The line-items table hid its Confidence column on desktop. Found from a browser screenshot and fixed.
  - Testing the edge cases found real bugs:
    - Unit prices like $0.045 were rounded to $0.05 before the line math.
    - "0.005" was read as a European "5".
    - A 2-page invoice was flagged as two invoices.
    - Discounts and shipping showed up as price differences.
    - A real Odoo invoice's "Disc.%" column was read as a $10 discount.
    - A real AWS invoice's per-service VAT rows were read as extra line items.

    Each one is fixed and has a test.

---

## What I'd do next with more time

1. **Connect to real data:** match against the supplier master list and purchase orders (three-way match). This is the biggest gain in trust.
2. **Don't rely on the AI's own confidence:** for scans and photos, always ask for review or run a second, independent read and compare.
3. **Bank detail change alerts against the supplier file:** today a "we've changed bank details" notice is flagged only when the AI spots it. Comparing every invoice's bank details with those on file would catch mandate fraud even when the notice is missing.
4. **Learn from corrections:** log clerk edits to measure accuracy per field over time and find weak spots.
5. **Batch upload and a queue view:** sort the week's invoices by status so clerks work on the 🔴 and 🟡 ones first.
6. **Audit trail:** who uploaded, who changed what, who confirmed. Councils need this for audit.
7. **Login and roles** through the council's SSO, with a second approver above a value threshold.
8. **Accessibility review** against WCAG 2.2 AA (a public-sector requirement).
9. **Data protection impact assessment (DPIA)** before any real data is used, and UK-hosted processing if the council requires it.
10. **Direct export** in the payment system's import format.

---

## Demo

▶️ **Video: (to be added)**

The demo uses only **real** public sample invoices, all in [`samples/real/`](samples/real/). They come from the open-source projects invoice-x/invoice2data and Azure-Samples, both MIT-licensed, and are listed with sources and licences in [`SOURCES.md`](samples/real/SOURCES.md). Upload them in this order:

| # | File | What it shows |
|---|------|---------------|
| 1 | `R3_qualityhosting_2page_german.pdf` | **A 2-page German invoice read as one invoice.** The header repeats on page 2. All 7 lines across both pages are read, and so are `34,73` and "7. Mai 2014". No VAT is invented: none is printed because the customer is in Hong Kong. |
| 2 | `R4_odoo_azure_interior_discounts.pdf` | **Discounts and partial tax.** A 10% line discount (1.00 → 0.90), tax on only some lines, and section subtotals, all reconciled to $279.84. The "Totals check" shows the arithmetic. |
| 3 | `R5_microsoft_contoso_previous_balance.pdf` | **The tool catches an error in the document itself.** It flags "1 × $1.00 = $1.00, but the line total says $100.00", and notes that the amount due ($610) includes a previous balance, so it isn't the invoice total ($110). Open the AI explanation to show how it tells the clerk what to check without deciding. |
| 4 | `R1_oyo_hotel_receipt_india.pdf` | **Not every document is an invoice.** An Indian hotel receipt for a room already paid is blocked as "not an invoice", with the GSTIN and ₹ amount still read. |
| 5 | `R6_microsoft_contoso_project_statement.pdf` | **A statement, an ambiguous US date (`9/10/2020`) and tax printed only as "3%".** Blocked, and the AI admits it wasn't sure of the tax amount. |
| 6 | `R7_microsoft_contoso_simple_invoice.png` | **A photo-style image of a high-value invoice.** $56,651.49 needs a second approver; there are no line items; "$" is settled by the US address. |
| 7 | `R4` again, after approving it | **The double payment caught:** 🔴 "Already approved on …". |
| 8 | Any of the 🟡 ones | **The clerk's final call:** tick the checklist, then approve one and disapprove another with a reason, and show the history. |

All the real files are years old, so each one also shows "Invoice date is more than a year old". That's expected.
