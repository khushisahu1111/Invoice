# Verification Log

**How I checked:** for every test invoice I wrote down the correct values by hand *before* running the tool, then compared every field. I also checked whether the status (🟢 / 🟡 / 🔴) was the right call.

**The most important result:** how many times the tool said 🟢 *Ready to approve* when it shouldn't have. That's the mistake that leads to a wrong payment.

All test invoices are made up and stored in [`samples/`](../samples/). None contain real supplier data.

---

## Summary

| # | Invoice | Type | Fields correct | Status given | Status expected | Pass? |
|---|---------|------|----------------|--------------|-----------------|-------|
| 1 | `01_clean_digital.pdf` | Clean digital PDF | <x / y> | <🟢> | 🟢 | <✅ / ❌> |
| 2 | `02_scanned_skewed.png` | Skewed, blurred, grayscale scan | <x / y> | | 🟢 / 🟡 | |
| 3 | `03_phone_photo.png` | Phone photo, shadows, angle, coffee ring | <x / y> | | 🟡 | |
| 4 | `04_totals_wrong.pdf` | Line items don't add up to the total | <x / y> | | 🔴 | |
| 5 | `05_duplicate_renumbered.pdf` | Same as #1, invoice no. `INV-0042` → `42` | <x / y> | | 🔴 | |
| 6 | `06_multipage_many_lines.pdf` | 2 pages, 25+ line items | <x / y> | | 🟢 / 🟡 | |
| 7 | `07_handwritten.png` | Handwritten amounts | <x / y> | | 🟡 | |
| 8 | `08_credit_note.pdf` | Credit note, not an invoice | <x / y> | | 🔴 / flagged | |
| 9 | `09_not_an_invoice.pdf` | A letter | n/a | | 🔴 | |
| 10 | `10_ambiguous_date.pdf` | Date `03/04/2026` (ambiguous) | <x / y> | | 🟡 | |

**Totals:** <x> / <y> fields correct · <x> / 10 statuses correct · **wrong 🟢 results: <n>**

---

## Detailed results

> Copy this block for each invoice.

### #1 — Clean digital PDF

**What it tests:** the baseline. If this fails, nothing else matters.

| Field | Expected | Extracted | Confidence | Correct? |
|-------|----------|-----------|------------|----------|
| Vendor | | | | |
| Invoice number | | | | |
| Invoice date | | | | |
| Due date | | | | |
| Line items (count) | | | | |
| Subtotal | | | | |
| VAT | | | | |
| Total | | | | |

**Checks fired:** <e.g. none>
**Status:** <🟢> (expected 🟢)
**What went wrong:** <nothing / describe>
**How I checked:** compared against the source PDF by hand
**Fix applied:** <n/a>

---

### #4 — Totals don't add up

**What it tests:** does the plain-code validator catch an arithmetic error on the invoice itself, even when the AI reads every number correctly?

| Field | Expected | Extracted | Confidence | Correct? |
|-------|----------|-----------|------------|----------|
| Line items sum | £1,150.00 | | | |
| Stated subtotal | £1,200.00 | | | |
| Total | | | | |

**Checks fired:** <e.g. "Line items (£1,150.00) ≠ subtotal (£1,200.00), difference £50.00">
**Status:** <🔴> (expected 🔴)
**What went wrong:** <…>
**How I checked:** I edited a line item amount in the sample on purpose
**Fix applied:** <…>

---

### #5 — Duplicate with changed invoice number

**What it tests:** the incident that started this project.

**Steps:** uploaded #1, then uploaded #5 (identical apart from the invoice number written as `42` instead of `INV-0042`).
**Expected:** 🔴 *Possible duplicate of invoice #1, processed <date>*
**Actual:** <…>
**What went wrong:** <e.g. the first version compared raw strings and missed it>
**Fix applied:** <e.g. normalise by removing the prefix, punctuation and leading zeros; unit test added in `tests/test_duplicates.*`>

---

## What the tool got wrong (honest list)

| # | Problem | Severity | Caught by a check? | Fix / status |
|---|---------|----------|--------------------|--------------|
| 1 | <e.g. handwritten "7" read as "1" on #7> | <High> | <Yes, the total check failed, so 🟡> | <Known limit, documented> |
| 2 | <e.g. vendor taken from the "Bill to" address, not the supplier> | <Medium> | <No> | <Prompt updated, re-tested ✅> |
| 3 | <e.g. `03/04/2026` read as US date> | <Medium> | <Partly, ambiguous dates now flagged> | <Fixed> |
| 4 | | | | |

---

## Unit tests

| Area | Tests | Passing |
|------|-------|---------|
| Arithmetic checks (lines → subtotal → total, rounding) | <n> | <n> |
| VAT rate check | <n> | <n> |
| Date checks | <n> | <n> |
| Invoice-number normalisation & duplicate matching | <n> | <n> |
| Status rules | <n> | <n> |

Run with: `<pytest / npm test>`
