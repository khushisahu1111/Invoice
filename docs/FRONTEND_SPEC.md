# Frontend Specification

Three files in `src/main/resources/static/`: `index.html`, `style.css`, `app.js`. Plain HTML, CSS and vanilla JavaScript. **No frameworks, no CDN, no build step.** Spring Boot serves them at `/`.

The user is a council clerk checking invoices all day. The design must be **plain, calm and readable**: lots of white space, a system font, a clear hierarchy. Don't copy any government or real organisation's branding. The page title is "Invoice Checker".

---

## 1. Layout

Desktop (≥ 1000 px): two columns. Mobile: stacked.

```
┌──────────────────────────────────────────────────────────────────────┐
│ Invoice Checker                         AI-assisted · a human decides │
├───────────────────────────────┬──────────────────────────────────────┤
│ 1. UPLOAD                     │ 3. RESULT                             │
│ ┌───────────────────────────┐ │ ┌──────────────────────────────────┐ │
│ │  Drop an invoice here      │ │ │ 🔴 BLOCKED, do not pay           │ │
│ │  or [Choose file]          │ │ │  2 problems must be fixed        │ │
│ │  PDF, PNG, JPG, WEBP ≤10MB │ │ └──────────────────────────────────┘ │
│ └───────────────────────────┘ │ Problems                              │
│ [Read invoice]                 │  ✖ Already confirmed on 12 Nov: …    │
│                               │  ⚠ The AI wasn't sure about the total │
│ 2. DOCUMENT PREVIEW           │  ℹ No due date found                  │
│ ┌───────────────────────────┐ │                                       │
│ │                           │ │ Invoice details        (editable)     │
│ │  <iframe> PDF / <img>     │ │ Field | Value [input] | Conf | Source │
│ │                           │ │                                       │
│ │                           │ │ Line items             (editable)     │
│ └───────────────────────────┘ │ Desc | Qty | Unit | VAT% | Total | ✓ │
│                               │                                       │
│                               │ Totals check                          │
│                               │  Line items sum £… · Subtotal £… ✓/✖ │
│                               │                                       │
│                               │ [Re-check]  [Download JSON]           │
│                               │ ☐ I have checked the highlighted…     │
│                               │ Override reason [textarea]            │
│                               │ [Confirm invoice]                     │
├───────────────────────────────┴──────────────────────────────────────┤
│ 4. RECENTLY CONFIRMED (history table)                                 │
│ Confirmed at | Vendor | Invoice no. | Date | Total | Status at confirm│
└──────────────────────────────────────────────────────────────────────┘
```

## 2. Sections in detail

### 2.1 Upload
- Drop zone (`dragover` / `drop`) plus a visible `<input type="file" accept=".pdf,.png,.jpg,.jpeg,.webp">` with a `<label>`.
- Before upload, the client checks size ≤ 10 MB and the extension. Errors show inline.
- The "Read invoice" button sends `POST /api/invoices/extract` with `FormData` (part name `file`).
- While waiting: disable the buttons and show a spinner with the text *"Reading the invoice… this usually takes 10–30 seconds. If the app was asleep, the first request can take about a minute."*

### 2.2 Document preview
- Shown as soon as a file is chosen, using `URL.createObjectURL(file)`: `<iframe>` for PDF, `<img>` for images. This lets the clerk compare values with the document side by side.
- Revoke the old object URL when a new file is chosen.

### 2.3 Status banner
`role="status"` and `aria-live="polite"`. Use **icon + text + colour**, never colour alone:

| Status | Colour (bg / border) | Icon | Title | Subtitle |
|---|---|---|---|---|
| READY | green `#e7f4ea` / `#1e7b34` | ✔ | "Ready to approve" | "All checks passed. Glance over it and confirm." |
| REVIEW | amber `#fff4e0` / `#b06000` | ⚠ | "Needs review" | "{n} item(s) need a human look." |
| BLOCKED | red `#fdecea` / `#b3261e` | ✖ | "Blocked, do not pay" | "{n} problem(s) must be fixed or overridden." |

### 2.4 Problems list
- One row per check, in server order. Icon per severity: BLOCK ✖ (red), REVIEW ⚠ (amber), INFO ℹ (grey).
- If `duplicates` isn't empty, show a box *"Possible duplicate of"* with a small table of the matches (vendor, invoice no., date, total, confirmed at, match type).
- Clicking a check scrolls to and focuses the first field in `check.fields`.

### 2.5 Invoice details table
Rows in this order: Vendor, Vendor VAT number, Vendor address, Customer, Invoice number, PO number, Invoice date, Due date, Currency, Subtotal, VAT, Total. Columns:
- **Field** label
- **Value**: an `<input>` (date fields use `type="text"` with placeholder `yyyy-mm-dd`; keep it simple)
- **Confidence**: badge HIGH (green) / MEDIUM (amber) / LOW (red). Once edited, the badge becomes "Edited" (blue).
- **Source text**: `sourceText` in a small monospace grey style, "–" if null

Highlighting: every field named in a BLOCK check gets a red left border on its row, and every field in a REVIEW check gets amber. Use the same field names as the API (`total`, `invoiceDate`, ...).

Editing a value sets that field's `edited = true` and `confidence = "HIGH"` in the in-memory extraction, and marks the result as stale. A note appears: *"You changed a value. Press Re-check."* Confirm stays disabled until Re-check is pressed.

### 2.6 Line items table
Columns: #, Description, Qty, Unit price, VAT %, Line total, Confidence. All cells are inputs, and edits follow the same rule as §2.5. Rows highlighted via `lineItems[i].lineTotal`. No add/remove rows in v1.

### 2.7 Totals check
A small summary computed **for display only**. The server's checks are the authority. Show: line items sum, subtotal, VAT, subtotal + VAT, total. Mark ✓/✖ for "lines = subtotal" and "subtotal + VAT = total". Use integer pence in JS (`Math.round(parseFloat(x)*100)`) to avoid float errors.

### 2.8 Actions
- **Re-check**: `POST /api/invoices/validate?fileName=...` with the current extraction JSON. It replaces the result and clears the stale flag.
- **Download JSON**: downloads `{fileName, extraction, checks, status}` as `<fileName>.checked.json` (a Blob plus a temporary `<a download>`).
- **Confirm** controls depend on status:
  - READY: "Confirm invoice" button enabled.
  - REVIEW: checkbox *"I have checked the highlighted fields against the document"*. Confirm is enabled only when it's ticked.
  - BLOCKED: textarea *"Override reason (required, at least 10 characters)"*, button text "Override and confirm". If the result has a non-overridable code (`NOT_AN_INVOICE`, `MULTIPLE_INVOICES`, `MISSING_REQUIRED`, `UNREADABLE_AMOUNT`, `UNREADABLE_DATE`), hide the override, show *"Fix the problems above, then Re-check."*, and disable Confirm.
- Confirm sends `POST /api/invoices/confirm` with `{extraction, fileName, acknowledged, overrideReason}`. On 201: show a success toast *"Confirmed and saved. Future uploads will be checked against it."*, refresh the history, and reset the result panel. On 400/409: show the `error` message, and if a `result` came back, render it.

### 2.9 History
- `GET /api/invoices` on page load and after each confirm.
- Table columns: Confirmed at (local date/time), Vendor, Invoice no., Invoice date, Total (formatted `£1,234.50`), Status at confirm (the same badge style), Override reason (if any).
- Empty state: *"No invoices confirmed yet."*

### 2.10 Errors
One error area at the top of the result column (`role="alert"`). Show the server's `error` text. Network failures show *"Could not reach the server. Check your connection and try again."*

## 3. JavaScript structure (`app.js`)

One file. `"use strict"`. No global leakage (wrap it in an IIFE or use a module script). Suggested functions:

```
state = { file, fileName, result, extraction, stale }
api.extract(file) / api.validate(extraction, fileName) / api.confirm(body) / api.history()
  → a fetch wrapper that parses JSON and throws {status, error, result} on non-2xx
renderResult(result) → renderBanner, renderChecks, renderDuplicates, renderFields,
                       renderLineItems, renderTotals, renderActions
renderHistory(list)
onFieldEdit(path, value)
formatMoney(str), formatDate(iso), el(tag, attrs, ...children)
```

**Security rule: never use `innerHTML` with any data from the server or the file.** Build the DOM with `document.createElement` and set `textContent` / `value`. A small `el()` helper makes this easy.

## 4. CSS (`style.css`)
- System font stack, base size 16px, line-height 1.5, max width 1400px, centred.
- Colours from §2.3, plus a neutral grey `#5f6368` for secondary text and borders `#dadce0`.
- Visible focus outline on all interactive elements (`outline: 3px solid #1a73e8`).
- Tables: zebra rows, sticky header for line items, horizontal scroll on small screens.
- Preview area height `75vh` on desktop, `50vh` on mobile.
- Respect `prefers-reduced-motion` (no spinner animation).

## 5. Accessibility checklist (WCAG 2.2 AA basics)
- Every input has a `<label>` (visually hidden is fine for table cells, via `aria-label`).
- Status is never shown by colour alone.
- Everything works with the keyboard alone (Tab / Enter / Space).
- Text contrast ≥ 4.5:1.
- `lang="en-GB"` on `<html>`.
