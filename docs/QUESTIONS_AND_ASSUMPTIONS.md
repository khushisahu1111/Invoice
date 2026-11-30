# Questions & Assumptions

These are the questions I would ask the council's accounts team before building this for real. None were answered during the challenge, so each one lists the assumption I made instead and what would change if that assumption turned out to be wrong.

Priority: **P1** = would block go-live · **P2** = shapes the design · **P3** = nice to know

---

## 1. The double-payment incident

| # | Question | Priority | Assumption I made | If I'm wrong |
|---|----------|----------|-------------------|--------------|
| 1.1 | How did last month's double payment happen? The same file entered twice, a supplier re-sending it, or a different invoice number on the second copy? | P1 | All three are possible, so duplicate detection uses normalised invoice number + vendor **and** vendor + amount + date | If it was always an exact resend, a simpler check is enough. If it was a supplier changing the invoice number, the fuzzy match matters even more |
| 1.2 | How far back should we check for duplicates? | P2 | 12 months | Longer means a bigger store and more false matches |
| 1.3 | Are some legitimate repeat invoices identical apart from the date (e.g. monthly rent)? | P2 | Yes, so the same amount from the same vendor on a *different* date gives 🟡 *possible duplicate*, not 🔴 | If there are none, it could be stricter |

## 2. Data, privacy and security

| # | Question | Priority | Assumption I made | If I'm wrong |
|---|----------|----------|-------------------|--------------|
| 2.1 | Can invoice contents be sent to a third-party AI provider? | P1 | Yes in principle, but only with a provider that does not train on the data or keep it. The prototype uses the free Gemini tier, which may use submitted content to improve Google's products, so I tested with made-up invoices and public open-source sample invoices only | Real use needs a paid tier with no-training terms, or a self-hosted or UK-hosted model, which changes the stack |
| 2.2 | Does the data have to stay in the UK? | P1 | Not for the prototype | Hosting and model choice change |
| 2.3 | Do invoices include personal data (sole traders, home addresses, bank details)? | P1 | Yes, so files are processed in memory and not stored | A DPIA is needed before go-live in either case |
| 2.4 | How long must records be kept, and where? | P2 | The payment system is the system of record. Uploaded files are never stored. For each decision (approved or disapproved) the tool keeps only what duplicate checks and the history need: vendor, invoice number, date, total, currency, the tool's status, check codes, the clerk's reason and file name (MongoDB Atlas) | The tool might need proper archive storage, or a retention period after which records are deleted |
| 2.5 | Who is allowed to use the tool? Is there SSO? | P2 | No login in the prototype | Add authentication and roles |

## 3. The invoices themselves

| # | Question | Priority | Assumption I made | If I'm wrong |
|---|----------|----------|-------------------|--------------|
| 3.1 | Can I see 20–30 real (redacted) invoices, including the worst ones? | P1 | I made my own messy samples (26 fictional ones) and also ran 7 real public sample invoices from open-source projects (see VERIFICATION_LOG) | Real data will show failure modes I didn't think of |
| 3.2 | What share are scans or photos rather than digital PDFs? | P2 | About half | More scans means more 🟡 results |
| 3.3 | Are any handwritten? | P2 | A few. In testing, the AI read a handwritten invoice correctly but rated every value HIGH confidence, so it is flagged 🟡 only because the AI notes the handwriting (AI notes count as 🟡) | If many are handwritten, I'd add a rule that every scan or photo needs review, rather than relying on the AI to say so |
| 3.4 | Are they all in GBP and English? Which countries do suppliers invoice from? | P2 | Not necessarily. The tool works out the supplier country (from the AI, the tax-ID prefix or the currency) and the currency on its own, and checks the tax rules of that country: UK VAT, Indian GST (CGST/SGST or IGST, GSTIN check digit, GST 2.0 rates), EU VAT, Australian GST (ABN check), and others. US sales tax rates are not checked because they vary by state and city. A foreign currency is flagged only when `HOME_CURRENCY` is set | A country with no rules in `TaxRules` still gets the arithmetic checks, but no rate or tax-ID check. Add its rates there |
| 3.5 | Multi-page invoices? Several invoices in one PDF? | P2 | Multi-page yes: a repeated header or "page x of y" is still one invoice. Several invoices in one file are blocked only when two or more different invoice numbers are found, and the clerk splits the file | Would need document splitting |
| 3.6 | Do credit notes come in through the same route? | P2 | Yes, so they're detected and flagged | They would need their own flow |
| 3.7 | Do invoices carry document discounts, shipping or rounding lines, or tax-inclusive prices? | P2 | Yes. The totals check tries the printed discount, charges, rounding and inclusive tax, and shows the formula it matched | If a supplier uses a layout the AI misreads, the check shows 🔴 TOTAL_MISMATCH with the formula, so the clerk can see why |
| 3.8 | Are pro forma invoices, quotes or payment receipts ever sent for payment? | P2 | They can arrive, so they are blocked as "not an invoice" | If pro formas are paid in advance, they would need their own route |

## 4. The payment process

| # | Question | Priority | Assumption I made | If I'm wrong |
|---|----------|----------|-------------------|--------------|
| 4.1 | Which payment system do you use, and which fields does it need? | P1 | The fields in the brief, available as a JSON download per invoice (no CSV export yet) | I'd match its import format |
| 4.2 | Do invoices need a purchase order number? Do you match against POs? | P1 | PO number is extracted if present, with no PO matching | PO matching becomes the strongest check |
| 4.3 | Is there a supplier master list (names, VAT numbers, bank details)? | P1 | Not available | Checking against it would catch fake suppliers and bank detail fraud |
| 4.4 | Is there an approval threshold (e.g. over £10k needs a second approver)? | P2 | Over a per-currency amount (£10,000, €11,500, $13,000, ₹11,00,000 and so on, set in `app.high-value-thresholds`) always gets at least 🟡 | Change the threshold setting |
| 4.5 | What should "safe to approve" mean to a clerk? | P1 | All required fields high-confidence, all checks pass, no duplicate | Change the status rules |
| 4.6 | Which is worse: a false 🟢 or a false 🔴? | P1 | A false 🟢 is much worse, so the tool leans cautious | If too many 🟡 results slow clerks down, the rules can be loosened |
| 4.7 | Should the AI recommend approve or reject? | P1 | No. The AI explains what it found and what to check, and the clerk decides | A recommendation could be added, but it would need careful testing against real decisions |

## 5. People and usage

| # | Question | Priority | Assumption I made | If I'm wrong |
|---|----------|----------|-------------------|--------------|
| 5.1 | How many clerks, and how comfortable are they with new tools? | P3 | A small team, used to forms | UI might need training or simplification |
| 5.2 | Do any users rely on screen readers or other assistive technology? | P2 | Possibly. Aim for WCAG 2.2 AA | Accessibility work needed |
| 5.3 | Do clerks process invoices one at a time or in batches? | P3 | One at a time for the prototype | Add a batch queue |
| 5.4 | Is there a budget for AI usage per invoice? | P3 | A few pence per invoice is acceptable | Use a cheaper model or a hybrid OCR approach |
