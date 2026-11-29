# The Invoice That Almost Got Paid: <Your Name>

> An AI-assisted invoice reader for a city council accounts team. It pulls out the fields, checks them, and tells the clerk which invoices are safe to approve and which need a person to look.

**Live demo:** <link to deployed app>
**Demo video (3–5 min):** <link>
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
| 2 | Can invoice data be sent to a third-party AI provider? Does it have to stay in the UK/EU? | GDPR, council data policy, supplier bank details | *Unanswered.* I assumed yes, as long as the provider doesn't train on it or keep it. The tool stores nothing by default |
| 3 | Which fields does the payment system actually need, and in what format? | Defines "done" for extraction and the export format | *Unanswered.* I assumed the fields in the brief, exported as JSON/CSV |
| 4 | Do invoices have to match a purchase order? Is there a supplier master list? | Matching against known data is the strongest check there is | *Unanswered.* I assumed no access, and left a stub where it would plug in |
| 5 | What should "safe to approve" mean? Is there a value threshold that always needs a second person? | Sets the rules for each status | *Unanswered.* I made my own rules (see Assumptions) |
| 6 | What do the worst scans look like: handwritten, photographed on a phone, faxed? | Sets the accuracy you can expect | *Unanswered.* I tested messy samples I made myself |

---

## Assumptions I made

- **Location and tax:** UK council, amounts in GBP, VAT at 20% / 5% / 0%. Other currencies are flagged for review, not rejected.
- **Human in the loop:** the tool never approves or pays. It gives each invoice one of three statuses:
  - 🟢 **Ready to approve**: every required field found with high confidence, every arithmetic check passes, no duplicate found.
  - 🟡 **Needs review**: low confidence on a field, a failed check, or a missing optional field. The problem fields are highlighted.
  - 🔴 **Blocked**: likely duplicate, totals off by more than a rounding margin, missing invoice number or total, or not an invoice at all.
- **Duplicate memory:** a lightweight store of invoices already processed (<SQLite / browser localStorage / JSON file>) stands in for the payment system's history.
- **Volume:** hundreds a week means a few per minute at peak. Real-time processing of one invoice at a time is fine, and batch upload is a nice extra.
- **One invoice per file.** Multi-invoice PDFs are flagged and not split.
- **Credit notes** are detected and flagged, not processed as invoices.
- **No login** in this prototype. A real deployment would sit behind the council's SSO.
- **Data retention:** uploaded files are processed in memory and not stored. Only the extracted fields needed for duplicate checks are kept.

The full reasoning is in [docs/QUESTIONS_AND_ASSUMPTIONS.md](docs/QUESTIONS_AND_ASSUMPTIONS.md).

---

## What I built and how to run it

### Overview

```
Upload (PDF / JPG / PNG)
      │
      ▼
AI extraction  ──►  structured JSON + per-field confidence + source text
      │
      ▼
Deterministic validation (code, not AI)
  • line items sum to subtotal
  • subtotal + VAT = total (±£0.02)
  • VAT rate is a valid UK rate
  • dates parse, due date ≥ invoice date, not far in the future
  • required fields present
      │
      ▼
Duplicate check against previously processed invoices
      │
      ▼
Review screen: fields, warnings, status (🟢 / 🟡 / 🔴), clerk can edit & confirm
      │
      ▼
Export (JSON / CSV)
```

### Key design choices

| Choice | Why |
|--------|-----|
| **The AI extracts, plain code validates** | Language models are good at reading messy layouts and unreliable at arithmetic. Every check that can be done in plain code is done in plain code, so the checks are predictable and testable. |
| **Structured output with a strict schema** | The model must return valid JSON matching a schema. Missing values are `null`, never guessed. The prompt explicitly forbids inventing values. |
| **Per-field confidence + source snippet** | The clerk sees the text on the invoice that each value came from, so checking it takes seconds. |
| **Duplicate check uses normalised keys** | `INV-0042`, `inv 42` and `0042` all normalise to `42`. Matching also falls back to vendor + total + date in case the invoice number differs. |
| **Statuses are rule-based, not AI-judged** | "Safe to approve" has to be explainable. Each status lists the exact reasons behind it. |
| **The clerk can correct any field** | Corrections re-run validation straight away. |
| **Nothing is auto-approved** | The tool sorts invoices for review. It doesn't make payment decisions. |

### Tech stack

- **Frontend:** <e.g. React / Next.js / Streamlit>
- **Backend:** <e.g. Python FastAPI / Node>
- **AI model:** <e.g. Claude (vision + structured output)>. Chosen because it reads scanned images directly, without a separate OCR step
- **Storage:** <e.g. SQLite> for duplicate detection
- **Hosting:** <e.g. Vercel / Render / Hugging Face Spaces / Streamlit Community Cloud>

### Run it locally

```bash
# 1. Clone
git clone <repo-url>
cd <repo-name>

# 2. Install dependencies
<e.g. pip install -r requirements.txt   or   npm install>

# 3. Configure
cp .env.example .env
# then set your API key in .env:
# ANTHROPIC_API_KEY=sk-...

# 4. Start
<e.g. uvicorn app.main:app --reload   or   npm run dev>

# 5. Open
http://localhost:<port>
```

### Run the tests

```bash
<e.g. pytest   or   npm test>
```

Sample invoices for testing are in [`samples/`](samples/).

### Project structure

```
├── app/                    # <backend / frontend code>
│   ├── extract.*           # AI extraction + prompt + schema
│   ├── validate.*          # arithmetic, date and VAT checks
│   ├── duplicates.*        # normalisation + duplicate matching
│   └── status.*            # rules that decide 🟢 / 🟡 / 🔴
├── samples/                # test invoices (clean + messy)
├── tests/                  # unit tests for validation & duplicates
├── docs/
│   ├── QUESTIONS_AND_ASSUMPTIONS.md
│   └── VERIFICATION_LOG.md
└── README.md
```

---

## How I checked it works

I tested **<N> invoices** across a range of quality and layouts. The full results, including everything the tool got wrong, are in [docs/VERIFICATION_LOG.md](docs/VERIFICATION_LOG.md).

**How I checked:**

1. **Ground truth by hand.** For each test invoice I wrote down the correct values before running the tool, then compared field by field.
2. **Unit tests** for the parts written in plain code: total checks, VAT checks, date logic, and invoice-number normalisation for duplicates.
3. **Deliberately broken invoices.** I edited invoices so the totals didn't add up, uploaded the same invoice twice, and changed its number format to see whether the checks caught it.
4. **Adversarial inputs.** A non-invoice document (a letter), a blank page, a rotated scan.

**Summary of results:**

| Metric | Result |
|--------|--------|
| Invoices tested | <N> |
| Fields extracted correctly | <x / y> |
| Errors the validator caught | <x / y> |
| Duplicates caught | <x / y> |
| Times it showed 🟢 when it should not have | <0 is the target; report honestly> |

**What it got wrong:** <one-line summary, e.g. "misread a handwritten 7 as 1 on a phone photo, but the total check caught it and the status dropped to 🟡">

---

## How I used AI tools

- **<Coding agent, e.g. Claude Code>** for scaffolding the project, writing boilerplate, and drafting unit tests. I reviewed every line, and rewrote <specific parts> where the generated code was wrong or too complex.
- **<Model, e.g. Claude>** as the extraction engine inside the product.
- **AI for test data:** <if used, e.g. generating varied fake invoices>. All sample invoices are made up and contain no real supplier data.
- **Where I didn't trust AI:** arithmetic, duplicate logic and status rules are plain code with tests, because they have to be predictable.
- **Mistakes the AI made that I caught:** <e.g. the agent's first duplicate check compared raw strings, so `INV-042` ≠ `42`; the model returned a guessed date instead of `null`>

---

## What I'd do next with more time

1. **Connect to real data:** match against the supplier master list and purchase orders (three-way match). This is the biggest gain in trust.
2. **Bank detail change alerts:** flag any invoice whose bank details differ from those on file for that supplier. This is a common fraud pattern (mandate fraud).
3. **Learn from corrections:** log clerk edits to measure accuracy per field over time and find weak spots.
4. **Batch upload and a queue view:** sort the week's invoices by status so clerks work on the 🔴 and 🟡 ones first.
5. **Audit trail:** who uploaded, who changed what, who confirmed. Councils need this for audit.
6. **Login and roles** through the council's SSO, with a second approver above a value threshold.
7. **Accessibility review** against WCAG 2.2 AA (a public-sector requirement).
8. **Data protection impact assessment (DPIA)** before any real data is used, and UK-hosted processing if the council requires it.
9. **Direct export** in the payment system's import format.

---

## Demo

▶️ **<link to a 3–5 minute video>**

What the video shows:
1. A clean invoice → 🟢 Ready to approve
2. A messy scan → 🟡 Needs review, with highlighted fields
3. An invoice whose totals don't add up → 🔴 Blocked
4. The same invoice uploaded twice → 🔴 Duplicate detected
5. A clerk correcting a field and the checks re-running
