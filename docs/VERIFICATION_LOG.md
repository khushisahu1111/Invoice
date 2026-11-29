# Verification Log

**How I checked:** for every test invoice I wrote down the correct values by hand *before* running the tool (`samples/expected/*.json`), then compared every field with the tool's real output (`samples/results/*.json`). I also checked whether the status (🟢 / 🟡 / 🔴) was the right call.

**The most important result:** how many times the tool said 🟢 *Ready to approve* when it shouldn't have. That's the mistake that leads to a wrong payment.

All test invoices are made up and stored in [`samples/`](../samples/). None contain real supplier data.

**Run details**
- Date: 29 November 2026, local app (`http://localhost:8080`), Spring Boot 4.2.0, AI model `gemini-3.5-flash-lite` (free tier), MongoDB Atlas M0. History empty at the start.
- Method: TEST_DATA_SPEC §3. Each file sent with `curl.exe -F file=@... /api/invoices/extract`, 5 s apart, in order 01 → 10. Sample 01 was confirmed straight after its run so 05 could be checked as a duplicate. Raw responses: `samples/results/NN_*.json`; timing log: `samples/results/run-log.txt`.
- No HTTP 429 (rate limit) and no Gemini errors during the run. Every sample succeeded on the first attempt.
- Fields compared: 12 header fields per invoice (vendor, vendor address, vendor VAT number, customer, invoice number, PO number, invoice date, due date, currency, subtotal, VAT, total) plus every line item (description, qty, unit price, VAT %, line total). Money compared as numbers; names and addresses ignoring case and punctuation; invoice numbers, PO numbers and dates exactly.
- After run 1, one rule was changed (see "Fix applied" under #3 and #7) and samples 02, 03 and 07 were re-run. Run-1 responses are kept as `samples/results/*.run1.json`. The tables below show the **final** results, with run 1 noted where it differed.

---

## Summary

| # | Invoice | Type | Fields correct | Status given | Status expected | Pass? |
|---|---------|------|----------------|--------------|-----------------|-------|
| 1 | `01_clean_digital.pdf` | Clean digital PDF | 12/12 · lines 3/3 | 🟢 | 🟢 | ✅ |
| 2 | `02_scanned_skewed.png` | Skewed, blurred, grayscale scan | 11/12 · lines 5/5 (run 1: 12/12) | 🟡 (run 1: 🟢) | 🟢 / 🟡 | ✅ |
| 3 | `03_phone_photo.png` | Phone photo, shadows, angle, coffee ring | 12/12 · lines 4/4 | 🟢 | 🟡 | ❌ |
| 4 | `04_totals_wrong.pdf` | Line items don't add up to the total | 12/12 · lines 3/3 | 🔴 | 🔴 | ✅ |
| 5 | `05_duplicate_renumbered.pdf` | Same as #1, invoice no. `INV-0042` → `42` | 12/12 · lines 3/3 | 🔴 | 🔴 | ✅ |
| 6 | `06_multipage_many_lines.pdf` | 2 pages, 28 line items | 12/12 · lines 28/28 | 🟢 | 🟢 / 🟡 | ✅ |
| 7 | `07_handwritten.png` | Handwritten amounts | 11/12 · lines 3/3 | 🟡 (run 1: 🟢) | 🟡 | ✅ (run 1: ❌) |
| 8 | `08_credit_note.pdf` | Credit note, not an invoice | 12/12 · lines 1/1 | 🔴 | 🔴 / flagged | ✅ |
| 9 | `09_not_an_invoice.pdf` | A letter | n/a | 🔴 | 🔴 | ✅ |
| 10 | `10_ambiguous_date.pdf` | Date `03/04/2026` (ambiguous) | 12/12 · lines 3/3 | 🟡 | 🟡 | ✅ |

**Totals:** 106 / 108 header fields correct and 53 / 53 line items exactly right (9 invoices; #9 not scored) · 9 / 10 statuses correct (run 1: 8 / 10) · **wrong 🟢 results: 1** (#3: 🟢 where 🟡 was expected; every value on it was in fact correct). Run 1 had 2 (#3 and #7). **🟢 given on an invoice with a wrong value: 0.**

---

## Detailed results

### #1 — Clean digital PDF

**What it tests:** the baseline. If this fails, nothing else matters.

| Field | Expected | Extracted | Confidence | Correct? |
|-------|----------|-----------|------------|----------|
| Vendor | Northbridge Office Supplies Ltd | Northbridge Office Supplies Ltd | HIGH | ✅ |
| Invoice number | INV-0042 | INV-0042 | HIGH | ✅ |
| Invoice date | 2026-11-16 | 2026-11-16 | HIGH | ✅ |
| Due date | 2026-12-16 | 2026-12-16 | HIGH | ✅ |
| Line items (count) | 3 | 3 (all 3 exactly right) | HIGH | ✅ |
| Subtotal | 250.00 | 250.00 | HIGH | ✅ |
| VAT | 50.00 | 50.00 | HIGH | ✅ |
| Total | 300.00 | 300.00 | HIGH | ✅ |

**Checks fired:** none
**Status:** 🟢 (expected 🟢) · 5.1 s
**What went wrong:** nothing. VAT number, address, customer, PO and currency also correct (12/12).
**How I checked:** compared against the source HTML/PDF by hand, then with the comparison script.
**Fix applied:** n/a. Confirmed (HTTP 201) so #5 could be tested against it.

---

### #2 — Skewed, blurred, grayscale scan

**What it tests:** a poor scan: page rotated −2.5°, blurred, low contrast, grayscale, with a faint diagonal "COPY" watermark.

| Field | Expected | Extracted | Confidence | Correct? |
|-------|----------|-----------|------------|----------|
| Vendor | Kestrel Grounds Maintenance | Kestrel Grounds Maintenance | HIGH | ✅ |
| Vendor VAT number | GB 987 6543 21 | `987 6543 21` (run 1: `GB 987 6543 21`) | HIGH | ❌ (run 1 ✅) |
| Invoice number | KGM-1187 | KGM-1187 | HIGH | ✅ |
| Invoice date | 2026-11-10 | 2026-11-10 | HIGH | ✅ |
| Due date | 2026-12-10 | 2026-12-10 | HIGH | ✅ |
| Line items (count) | 5 | 5 (all 5 exactly right) | HIGH | ✅ |
| Subtotal | 720.00 | 720.00 | HIGH | ✅ |
| VAT | 144.00 | 144.00 | HIGH | ✅ |
| Total | 864.00 | 864.00 | HIGH | ✅ |

**Checks fired:** AI_NOTE "Document is marked with a large watermark reading 'COPY'." (REVIEW since the fix; INFO in run 1)
**Status:** 🟡 (expected 🟢 or 🟡; run 1 gave 🟢) · 7.8 s (run 1: 4.7 s)
**What went wrong:** on the re-run, and again in the browser test, the AI dropped the "GB" prefix from the VAT number while its own `sourceText` showed `GB 987 6543 21`. That's 2 wrong out of 3 reads, all rated HIGH confidence. The digits were right and `987654321` is still a valid UK format, so no check fires. Harmless here, but it shows the same file can give slightly different output between runs, even at temperature 0.
**How I checked:** comparison script; browser test corrected the field and re-checked (field shown as "Edited", status stayed 🟡 because of the watermark note).
**Fix applied:** none needed for the VAT prefix. Status changed to 🟡 by the AI_NOTE rule change (see #7).

---

### #3 — Phone photo

**What it tests:** a photo of a printed invoice on a desk: rotated 4°, shading across the page, and a coffee ring over the unit-price column of all four lines.

| Field | Expected | Extracted | Confidence | Correct? |
|-------|----------|-----------|------------|----------|
| Vendor | Brightwater Plumbing & Heating Ltd | Brightwater Plumbing & Heating Ltd | HIGH | ✅ |
| Invoice number | BPH-2207 | BPH-2207 | HIGH | ✅ |
| Invoice date | 2026-11-05 | 2026-11-05 | HIGH | ✅ |
| Due date | 2026-12-05 | 2026-12-05 | HIGH | ✅ |
| Line items (count) | 4 | 4 (all 4 exactly right, incl. unit prices under the coffee ring) | HIGH | ✅ |
| Subtotal | 293.00 | 293.00 | HIGH | ✅ |
| VAT | 58.60 | 58.60 | HIGH | ✅ |
| Total | 351.60 | 351.60 | HIGH | ✅ |

**Checks fired:** none (both runs)
**Status:** 🟢 (expected 🟡) · 24.8 s (run 1: 5.6 s)
**What went wrong:** every value was read correctly, but the AI rated every field HIGH confidence and wrote no notes. So nothing could push it to 🟡. The spec relies on the AI's own low confidence for photos (LOW_CONFIDENCE), and that never fired. The 🟢 happened to be right, but the tool had no way to know.
**How I checked:** comparison script, both runs.
**Fix applied:** the AI_NOTE change (see #7) does not help here because there was no note. **Open: known limit.** Self-reported AI confidence can't be trusted to flag photos.

---

### #4 — Totals don't add up

**What it tests:** does the plain-code validator catch an arithmetic error on the invoice itself, even when the AI reads every number correctly?

| Field | Expected | Extracted | Confidence | Correct? |
|-------|----------|-----------|------------|----------|
| Line items sum | £1,150.00 | £1,150.00 (550 + 300 + 300, all 3 lines exactly right) | HIGH | ✅ |
| Stated subtotal | £1,200.00 | £1,200.00 | HIGH | ✅ |
| VAT | £240.00 | £240.00 | HIGH | ✅ |
| Total | £1,440.00 | £1,440.00 | HIGH | ✅ |

**Checks fired:** LINE_ITEMS_MISMATCH (BLOCK) "Line items add up to £1,150.00 but the subtotal says £1,200.00 (difference £50.00)."
**Status:** 🔴 (expected 🔴) · 3.5 s
**What went wrong:** nothing. The AI copied the printed (wrong) subtotal rather than "fixing" it, and the plain-code check caught the £50 gap. Other 8 header fields also correct (12/12).
**How I checked:** the sample was built with line totals that deliberately add up to £50 less than the printed subtotal.
**Fix applied:** n/a

---

### #5 — Duplicate with changed invoice number

**What it tests:** the incident that started this project.

**Steps:** uploaded and confirmed #1 (`INV-0042`, "Northbridge Office Supplies Ltd"), then uploaded #5. #5 is identical except the invoice number is printed as `42` and the vendor as "Northbridge Office Supplies **Limited**".
**Expected:** 🔴 *Possible duplicate of invoice #1, confirmed earlier the same day*
**Actual:** 🔴 DUPLICATE_EXACT (BLOCK): "Already confirmed on 29 Nov 2026: Northbridge Office Supplies Ltd invoice INV-0042 for £300.00." Duplicate table: EXACT match to the confirmed #1. All 12 header fields and 3 lines read correctly (`42` and "Limited" exactly as printed).
**What went wrong:** nothing. Normalisation turned `42` and `INV-0042` into the same key `42`, and "Ltd"/"Limited" into the same vendor key `northbridge office supplies`.
**Fix applied:** n/a. Covered by unit tests in `NormalizerTest` and `DuplicateServiceTest` (`INV-0042` vs `42`, `ACME Ltd` vs `Acme Limited`). In the browser test the duplicate was overridden with a reason; it was saved as BLOCKED with the reason shown in history.

---

### #6 — Two pages, 28 line items

**What it tests:** 18 lines on page 1, lines 19–28 and the only totals on page 2. Does the AI copy every line from both pages without merging or skipping?

| Field | Expected | Extracted | Confidence | Correct? |
|-------|----------|-----------|------------|----------|
| Vendor | Fernhill Catering Supplies Ltd | Fernhill Catering Supplies Ltd | HIGH | ✅ |
| Invoice number | FCS/2026/0318 | FCS/2026/0318 | HIGH | ✅ |
| Invoice date | 2026-11-18 | 2026-11-18 | HIGH | ✅ |
| Due date | 2026-12-18 | 2026-12-18 | HIGH | ✅ |
| Line items (count) | 28 | 28 (all 28 exactly right) | HIGH | ✅ |
| Subtotal | 702.70 | 702.70 | HIGH | ✅ |
| VAT | 140.54 | 140.54 | HIGH | ✅ |
| Total | 843.24 | 843.24 | HIGH | ✅ |

**Checks fired:** none
**Status:** 🟢 (expected 🟢 or 🟡)
**What went wrong:** no value was wrong, but this one took **56.4 s**, compared with 2.6–5.1 s for the one-page PDFs. The server timeout for the AI call is 90 s, so a longer invoice could time out (502 "timed out").
**How I checked:** comparison script, line by line against the generated ground truth.
**Fix applied:** none. Recorded as a known limit.

---

### #7 — Handwritten amounts

**What it tests:** a pre-printed invoice pad filled in by hand (handwriting font, blue ink). In line 1's total (175.00) the "7" has its top stroke cut off so it looks like a "1" (it reads like "1/5.00"). If the AI read 115.00, the line maths and line-items checks should fire.

| Field | Expected | Extracted | Confidence | Correct? |
|-------|----------|-----------|------------|----------|
| Vendor | Moss & Daughter Joinery | Moss & Daughter Joinery | HIGH | ✅ |
| Customer | Riverton Borough Council | Riverton Borough Council, Town Hall | HIGH | ❌ (see below) |
| Invoice number | MD-0217 | MD-0217 | HIGH | ✅ |
| Invoice date | 2026-11-18 | 2026-11-18 | HIGH | ✅ |
| Due date | 2026-12-02 | 2026-12-02 | HIGH | ✅ |
| Line items (count) | 3 | 3 (all exactly right; line 1 total read as **175.00**, the true value) | HIGH | ✅ |
| Subtotal | 306.50 | 306.50 | HIGH | ✅ |
| VAT | 61.30 | 61.30 | HIGH | ✅ |
| Total | 367.80 | 367.80 | HIGH | ✅ |

**Checks fired:** run 1: AI_NOTE (INFO) "Invoice details are handwritten." Final: AI_NOTE (REVIEW) "Some values are handwritten."
**Status:** 🟡 (expected 🟡; run 1 gave 🟢) · 3.2 s (run 1: 5.9 s)
**What went wrong:**
1. The AI rated every handwritten value HIGH confidence, including the doctored "7". So LOW_CONFIDENCE never fired, and in run 1 a handwritten invoice came out 🟢. The amounts happened to be right (it read 175.00, perhaps helped by the unit price 175.00 on the same line; there's no way to tell), but the safety net the spec relies on didn't work.
2. Customer read as "Riverton Borough Council, Town Hall". That's exactly what is handwritten on the form; my ground truth was stricter than the document. No check uses the customer name, so this has no effect.
**How I checked:** comparison script; browser test confirmed it as 🟡 with the "I have checked the highlighted fields" box ticked.
**Fix applied:** rule 24 **AI_NOTE changed from INFO to REVIEW** (agreed with the user, logged in the Deviations log). New tests: `ValidationServiceTest.aiNotesNeedReview`, `blankAiNotesAreIgnored` and `StatusServiceTest.handwrittenInvoiceWithOnlyAnAiNoteNeedsReview`. Re-ran 02, 03, 07: 07 → 🟡 ✅, 02 → 🟡 (allowed), 03 still 🟢 (no note).

---

### #8 — Credit note

**What it tests:** a credit note sent the same way as invoices must not be treated as an invoice.

| Field | Expected | Extracted | Confidence | Correct? |
|-------|----------|-----------|------------|----------|
| Document type | CREDIT_NOTE | CREDIT_NOTE | – | ✅ |
| Vendor | Ashgrove Print & Signage Ltd | Ashgrove Print & Signage Ltd | HIGH | ✅ |
| Number | CN-0007 | CN-0007 | HIGH | ✅ |
| Date | 2026-11-20 | 2026-11-20 | HIGH | ✅ |
| Due date | none | null | LOW | ✅ |
| Line items (count) | 1 | 1 (exactly right, −50.00) | HIGH | ✅ |
| Subtotal | −50.00 | −50.00 | HIGH | ✅ |
| VAT | −10.00 | −10.00 | HIGH | ✅ |
| Total | −60.00 | −60.00 | HIGH | ✅ |

**Checks fired:** CREDIT_NOTE (BLOCK) "This is a credit note. Credit notes are handled separately." · OPTIONAL_MISSING (INFO) "No due date found."
**Status:** 🔴 (expected 🔴 / flagged) · 3.2 s
**What went wrong:** nothing (12/12).
**How I checked:** comparison script.
**Fix applied:** n/a

---

### #9 — Not an invoice (a letter)

**What it tests:** a supplier letter about new opening hours, with no amounts. It must be blocked and can't be overridden.

**Checks fired:** NOT_AN_INVOICE (BLOCK) · MISSING_REQUIRED ×2 (invoice number, total) · NO_LINE_ITEMS (REVIEW) · CURRENCY_ASSUMED, OPTIONAL_MISSING ×3 (INFO) · AI_NOTE "Document is a notification letter regarding trade counter opening hours, not an invoice." (INFO at the time of this run, before the rule change; under the new rule it would be REVIEW, which makes no difference to 🔴)
**Status:** 🔴 (expected 🔴) · 2.6 s. Can't be overridden: Confirm stays disabled in the UI, and the API returns 409 even with a reason (unit-tested).
**What went wrong:** the AI copied the letter's date (14 November 2026) into "invoice date" with HIGH confidence. My ground truth was "none", because a letter has no invoice date. No effect: the document is blocked as not an invoice. Fields are not scored for this sample.
**How I checked:** comparison script.
**Fix applied:** n/a

---

### #10 — Ambiguous date

**What it tests:** `03/04/2026` could be 3 April or 4 March. The tool must read it the UK way and ask a human to check.

| Field | Expected | Extracted | Confidence | Correct? |
|-------|----------|-----------|------------|----------|
| Vendor | Calder Valley IT Services Ltd | Calder Valley IT Services Ltd | HIGH | ✅ |
| Invoice number | CV-1042 | CV-1042 | HIGH | ✅ |
| Invoice date | 2026-04-03 (printed 03/04/2026) | 2026-04-03 | HIGH | ✅ |
| Due date | 2026-05-03 (printed 03/05/2026) | 2026-05-03 | HIGH | ✅ |
| Line items (count) | 3 | 3 (all exactly right; amounts printed without £) | HIGH | ✅ |
| Subtotal | 4200.00 | 4200.00 | HIGH | ✅ |
| VAT | 840.00 | 840.00 | HIGH | ✅ |
| Total | 5040.00 | 5040.00 | HIGH | ✅ |

**Checks fired:** DATE_AMBIGUOUS (REVIEW) ×2: "Date '03/04/2026' was read as 3 April 2026 (UK day/month order). Please check." and the same for '03/05/2026'.
**Status:** 🟡 (expected 🟡) · 2.9 s
**What went wrong:** nothing (12/12). The AI used UK day/month order as told.
**How I checked:** comparison script, and in the browser: the clerk re-typed both dates after checking them. After Re-check, each DATE_AMBIGUOUS warning disappeared as its date was edited, the status went to 🟢, and it was confirmed.
**Fix applied:** n/a

---

## Browser checks (TEST_DATA_SPEC §3 step 4)

Driven in headless Microsoft Edge through the DevTools protocol against the running app (real Gemini and Atlas). Each step clicked the real buttons and typed into the real inputs.

| Step | Sample | Result |
|------|--------|--------|
| Edit a field, then Re-check | #10 | ✅ Editing the invoice date shows "You changed a value. Press Re-check." and disables Confirm. After Re-check its DATE_AMBIGUOUS warning is gone and the due-date one stays. Editing the due date and pressing Re-check again gives 🟢. |
| One 🟢 confirm | #10 (after edits) | ✅ "Confirmed and saved…" message; history row added |
| One 🟡 confirm with the checkbox | #7 | ✅ Confirm disabled until "I have checked the highlighted fields" is ticked; saved as REVIEW |
| One duplicate override with a reason | #5 | ✅ 🔴 DUPLICATE_EXACT with the duplicate table; saved as BLOCKED with the reason (server log `override=true`, reason shown in history) |
| Correct a wrong AI value, then Re-check | #2 | ✅ VAT number read as `987 6543 21`; corrected to `GB 987 6543 21`; Re-check keeps it, shown as "Edited" |
| JavaScript errors | all | none |

**Problem during the browser run:** the PC lost its connection to MongoDB Atlas for about a minute (`UnknownHostException`, socket timeouts in the server log). The override for #5 had already been saved, but the history refresh straight after failed with a 500, and the next upload (#2) got no result while the database was unreachable. The #2 step and the history check were re-run once the connection was back, and both passed.

---

## Later change: Approve / Disapprove and the new UI (30 November 2026)

After the run above, the clerk's decision became an explicit **Approve** or **Disapprove**, and the UI was redesigned (see the Deviations log). The sample results above are unchanged: the AI and the checks were not touched. The only server-side wording change is that duplicate messages now say "Already approved on…", where the results above say "Already confirmed on…".

Checked in headless Edge against the running app (real Gemini and Atlas), 18 / 18 steps passed:

| Step | Result |
|------|--------|
| 🟢 invoice: edit a field (Approve disables, Disapprove stays available), Re-check, Approve | ✅ green "Approved" stamp, history row, panel cleared |
| Same invoice again → 🔴 duplicate | ✅ "Override and approve" stays disabled until a reason is typed; saved with the reason |
| Hard block (invoice number cleared) | ✅ Approve disabled with "This can't be approved yet…"; Disapprove opens a reason box; Cancel returns |
| Disapprove sample #3 | ✅ disabled with a 5-character reason, enabled with a full one; red "Disapproved" stamp; history shows a red Disapproved badge and the reason; summary "8 decisions so far: 7 approved, 1 disapproved" |
| Re-upload sample #3 after disapproving it | ✅ 🟡 "Disapproved before, on 29 Nov 2026: Brightwater Plumbing & Heating Ltd invoice BPH-2207 for £351.60. Reason given: …" (a warning, not a block) |
| Phone width (390 px) | ✅ no sideways scrolling of the page; tables scroll inside their boxes |
| JavaScript errors | none |

Unit and API tests after the change: **209, 0 failures** (8 new: disapprove saves the reason, works on a hard block, rejects a short reason or a missing extraction; confirm records APPROVED; a disapproved match warns instead of blocking; a weak disapproved match is ignored; older records without a decision still count as approved).

---

## What the tool got wrong (honest list)

| # | Problem | Severity | Caught by a check? | Fix / status |
|---|---------|----------|--------------------|--------------|
| 1 | AI rated **every** field HIGH confidence on the handwritten invoice (#7) and the phone photo (#3), including a deliberately doctored "7". Both came out 🟢 in run 1 instead of 🟡. | High | No. LOW_CONFIDENCE depends on the AI's own confidence, which never dropped. | AI_NOTE changed to REVIEW (agreed deviation), so #7 is now 🟡 via the AI's note "Some values are handwritten." Re-tested ✅ |
| 2 | #3 (phone photo) still 🟢: the AI gave HIGH confidence and wrote no note. | Medium (all values were correct, but nothing would have flagged it if one hadn't been) | No | **Open, known limit:** self-reported confidence is not a reliable signal for photos and scans |
| 3 | #2 VAT number returned without its "GB" prefix in 2 of 3 reads (HIGH confidence), while its own source text showed "GB 987 6543 21". Output varies between runs even at temperature 0. | Low (digits correct, still a valid UK format) | No (and doesn't need to be) | Known limit; the clerk can correct it in the UI (tested) |
| 4 | #9: the letter's date was taken as an invoice date (HIGH confidence). | Low | Not needed: blocked as NOT_AN_INVOICE, which can't be overridden | No change |
| 5 | #6 (2 pages, 28 lines) took 56 s; the AI timeout is 90 s. A longer invoice could fail with "timed out". | Medium | n/a | Known limit; the timeout can be raised with `app.gemini.timeout-seconds` |
| 6 | When MongoDB Atlas is unreachable, `/extract` and history fail with a generic 500 "Something went wrong", because duplicate checks need the database. | Medium (fails safe: nothing is shown as 🟢) | n/a | Known limit; the error message could be more specific |
| 7 | #7 customer read as "Riverton Borough Council, Town Hall" | None (matches what is written; my ground truth was stricter) | n/a | No change |

**What worked well:** all 53 line items exactly right across 9 invoices, including all 28 on the two-page invoice and the four under the coffee ring. The AI copied the wrong subtotal on #4 instead of correcting it, and the plain-code check caught it. The renumbered duplicate (#5) was caught as EXACT. The credit note and the letter were blocked. Both ambiguous dates were flagged.

---

## Unit tests

`.\mvnw.cmd test` on 29 Nov 2026: **201 tests, 0 failures** (from the Surefire reports).

| Area | Tests | Passing |
|------|-------|---------|
| Arithmetic checks (lines → subtotal → total, rounding, unreadable amounts, `Money` parsing) | 48 | 48 |
| VAT rate and VAT number checks | 14 | 14 |
| Date checks (unreadable, ambiguous, future, old, due before invoice, `DateParsing`) | 30 | 30 |
| Invoice-number normalisation & duplicate matching | 37 | 37 |
| Status rules | 6 | 6 |
| Other validation rules (document type, required fields, confidence, line items, currency, high value, info, AI notes, rule order) | 34 | 34 |
| File type checks (`FileGuard`) | 10 | 10 |
| API endpoints (`InvoiceControllerTest`: extract, validate, confirm, history) | 22 | 22 |

Run with: `.\mvnw.cmd test`
