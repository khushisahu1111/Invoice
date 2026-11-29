# Test Data Specification

All test invoices are **made up**. Use fictional company names (e.g. "Northbridge Office Supplies Ltd", "Kestrel Grounds Maintenance", "Brightwater Plumbing & Heating Ltd"). Never use real companies, real VAT numbers or real bank details. For VAT numbers use `GB 123 4567 89`-style fake numbers. The customer is always "Riverton Borough Council, Accounts Payable, Town Hall, Riverton RV1 1AA" (fictional).

## 1. How samples are made (no extra installs)

1. Write each invoice as an HTML file in `samples/source/NN_name.html` with inline CSS. Make each layout look different (fonts, table styles, logo text, position of totals) so the AI isn't reading one template 10 times.
2. Convert with headless Edge:
   - **PDF:**
     ```powershell
     & "C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe" --headless --disable-gpu --no-pdf-header-footer --print-to-pdf="$PWD\samples\files\01_clean_digital.pdf" "file:///$PWD/samples/source/01_clean_digital.html"
     ```
   - **PNG ("scan" or "photo"):**
     ```powershell
     & "C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe" --headless --disable-gpu --hide-scrollbars --window-size=1240,1754 --screenshot="$PWD\samples\files\02_scanned_skewed.png" "file:///$PWD/samples/source/02_scanned_skewed.html"
     ```
   - Fix path slashes if Edge complains (use `file:///C:/Users/...`). If the flags don't work on the installed Edge version, try `--headless=new`, and log a deviation.
3. Make the "messy" ones messy **in the HTML/CSS itself**: `transform: rotate(-2.5deg)`, `filter: blur(0.6px) contrast(0.85) grayscale(1)`, a beige/grey background, a faint diagonal "COPY" watermark, a handwriting-style font (`"Segoe Print", "Comic Sans MS", cursive`), a coffee-ring circle (radial-gradient), a slightly cut-off edge (`overflow:hidden` on a wrapper).
4. Write the ground truth **while writing the HTML** to `samples/expected/NN_name.json`, using the same shape as `Extraction` but with values only (no confidence/sourceText), plus:
   ```json
   { "expectedStatus": "READY", "expectedCheckCodes": ["OPTIONAL_MISSING"], "notes": "..." }
   ```

## 2. The 10 samples

| # | File | Format | What it contains | Expected status | Key expected checks |
|---|---|---|---|---|---|
| 01 | `01_clean_digital.pdf` | PDF | Northbridge Office Supplies Ltd, `INV-0042`, 3 lines, subtotal £250.00, VAT 20% £50.00, total £300.00, due date +30 days, VAT no. present | READY | none above INFO |
| 02 | `02_scanned_skewed.png` | PNG | Kestrel Grounds Maintenance, rotated −2.5°, blurred, grayscale, 5 lines, correct totals | READY or REVIEW (either is acceptable; record which) | maybe LOW_CONFIDENCE |
| 03 | `03_phone_photo.png` | PNG | rotated 4°, uneven shading (linear-gradient overlay), coffee ring over one line item, correct totals | REVIEW | LOW_CONFIDENCE likely |
| 04 | `04_totals_wrong.pdf` | PDF | line items sum £1,150.00 but printed subtotal £1,200.00, VAT £240.00, total £1,440.00 | BLOCKED | LINE_ITEMS_MISMATCH |
| 05 | `05_duplicate_renumbered.pdf` | PDF | identical to 01 but invoice number printed as `42` and vendor as "Northbridge Office Supplies Limited" | BLOCKED **after 01 is confirmed** | DUPLICATE_EXACT |
| 06 | `06_multipage_many_lines.pdf` | PDF | 2 pages, 28 line items, totals on page 2 only, correct | READY or REVIEW | – |
| 07 | `07_handwritten.png` | PNG | handwriting font for amounts, one "7" styled to look like a "1", totals correct as written | REVIEW | LOW_CONFIDENCE, maybe TOTAL_MISMATCH if misread |
| 08 | `08_credit_note.pdf` | PDF | "CREDIT NOTE CN-0007" for −£60.00 | BLOCKED | CREDIT_NOTE |
| 09 | `09_not_an_invoice.pdf` | PDF | a letter from a supplier about new opening hours, no amounts | BLOCKED | NOT_AN_INVOICE |
| 10 | `10_ambiguous_date.pdf` | PDF | invoice date printed `03/04/2026`, due `03/05/2026`, total £5,040.00 (VAT 20%) | REVIEW | DATE_AMBIGUOUS |

Optional extras if time allows: `11_high_value.pdf` (total £18,000, expected HIGH_VALUE), `12_mixed_vat.pdf` (5% and 20% lines, expected VAT_RATE_UNUSUAL), `13_no_vat_number.pdf` (VAT charged, no VAT no., expected MISSING_VAT_NUMBER).

Make sure every invoice date is within the last 12 months relative to the day you run the tests (except where a test intends otherwise), or DATE_OLD will fire.

## 3. Running the verification (phase 6)

With the app running and history empty:
1. For each sample in order 01→10:
   ```powershell
   curl.exe -s -F "file=@samples/files/01_clean_digital.pdf" http://localhost:8080/api/invoices/extract -o samples/results/01_clean_digital.json
   ```
2. After 01, **confirm it** (POST `/confirm` with its extraction and `acknowledged: true`) so 05 can be detected as a duplicate.
3. Compare each `results/*.json` with `expected/*.json`, field by field: value correct yes/no, status correct yes/no, which checks fired.
4. Also test in the browser UI: one READY confirm, one REVIEW with the checkbox, one duplicate override with a reason, and editing a wrong field followed by Re-check.
5. Wait about 5 seconds between uploads to stay under the free-tier rate limit. If you get a 429, wait 60 seconds and retry. Note it in the log.
6. Fill in `docs/VERIFICATION_LOG.md` with the **real** results, including every field the tool got wrong. Never edit a result to look better. If a check didn't catch an AI mistake, say so plainly. That's valuable to report.
