package com.invoicechecker.check;

import static com.invoicechecker.model.Severity.BLOCK;
import static com.invoicechecker.model.Severity.INFO;
import static com.invoicechecker.model.Severity.REVIEW;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;

import com.invoicechecker.config.AppProperties;
import com.invoicechecker.model.Check;
import com.invoicechecker.model.Confidence;
import com.invoicechecker.model.DocumentType;
import com.invoicechecker.model.Extraction;
import com.invoicechecker.model.Field;
import com.invoicechecker.model.LineItem;
import com.invoicechecker.model.Severity;

/**
 * The plain-Java checks (BACKEND_SPEC §4), run in rule order 1–24. No AI.
 * A field with edited = true never produces LOW_CONFIDENCE or DATE_AMBIGUOUS.
 */
@Service
public class ValidationService {

	private static final Pattern VAT_NUMBER = Pattern.compile("^(GB)?(\\d{9}|\\d{12})$");
	private static final Pattern QUANTITY = Pattern.compile("^-?\\d+(\\.\\d+)?$");
	private static final BigDecimal HUNDRED = new BigDecimal("100");

	private static final Map<String, String> LABELS = Map.ofEntries(
			Map.entry("vendorName", "Vendor name"),
			Map.entry("vendorVatNumber", "VAT number"),
			Map.entry("invoiceNumber", "Invoice number"),
			Map.entry("invoiceDate", "Invoice date"),
			Map.entry("dueDate", "Due date"),
			Map.entry("currency", "Currency"),
			Map.entry("subtotal", "Subtotal"),
			Map.entry("vatAmount", "VAT amount"),
			Map.entry("total", "Total"));

	private final BigDecimal tol;
	private final BigDecimal highValueThreshold;
	private final Clock clock;

	public ValidationService(AppProperties props, Clock clock) {
		this.tol = props.moneyTolerance();
		this.highValueThreshold = props.highValueThreshold();
		this.clock = clock;
	}

	public List<Check> validate(Extraction e) {
		List<Check> checks = new ArrayList<>();
		DocumentType type = e.documentType() == null ? DocumentType.OTHER : e.documentType();
		List<LineItem> lines = e.lineItems() == null ? List.of() : e.lineItems();
		List<String> notes = e.aiNotes() == null ? List.of() : e.aiNotes();

		Optional<BigDecimal> subtotal = Money.parse(val(e.subtotal()));
		Optional<BigDecimal> vat = Money.parse(val(e.vatAmount()));
		Optional<BigDecimal> total = Money.parse(val(e.total()));
		Optional<LocalDate> invoiceDate = DateParsing.parseIso(val(e.invoiceDate()));
		Optional<LocalDate> dueDate = DateParsing.parseIso(val(e.dueDate()));
		LocalDate today = LocalDate.now(clock);

		// 1–3: document type
		if (type == DocumentType.OTHER) {
			checks.add(check("NOT_AN_INVOICE", BLOCK, "This doesn't look like an invoice."));
		}
		if (type == DocumentType.CREDIT_NOTE) {
			checks.add(check("CREDIT_NOTE", BLOCK, "This is a credit note. Credit notes are handled separately."));
		}
		if (e.multipleInvoices()) {
			checks.add(check("MULTIPLE_INVOICES", BLOCK,
					"This file contains more than one invoice. Upload them separately."));
		}

		// 4: required fields
		requireValue(checks, "vendorName", e.vendorName());
		requireValue(checks, "invoiceNumber", e.invoiceNumber());
		requireValue(checks, "invoiceDate", e.invoiceDate());
		requireValue(checks, "total", e.total());

		// 5: amounts that can't be read
		unreadableAmount(checks, "subtotal", val(e.subtotal()));
		unreadableAmount(checks, "vatAmount", val(e.vatAmount()));
		unreadableAmount(checks, "total", val(e.total()));
		for (int i = 0; i < lines.size(); i++) {
			String lt = lines.get(i).lineTotal();
			if (lt != null && Money.parse(lt).isEmpty()) {
				checks.add(check("UNREADABLE_AMOUNT", BLOCK,
						"Line " + (i + 1) + " total '" + lt + "' could not be read as an amount.",
						lineField(i)));
			}
		}

		// 6: dates that can't be read
		if (val(e.invoiceDate()) != null && invoiceDate.isEmpty()) {
			checks.add(check("UNREADABLE_DATE", BLOCK,
					"Invoice date '" + val(e.invoiceDate()) + "' could not be read.", "invoiceDate"));
		}
		if (val(e.dueDate()) != null && dueDate.isEmpty()) {
			checks.add(check("UNREADABLE_DATE", REVIEW,
					"Due date '" + val(e.dueDate()) + "' could not be read.", "dueDate"));
		}

		// 7: total must be positive on an invoice
		if (type == DocumentType.INVOICE && total.isPresent() && total.get().signum() <= 0) {
			checks.add(check("INVALID_TOTAL", BLOCK, "Total must be greater than zero.", "total"));
		}

		// 8: subtotal + VAT = total
		if (subtotal.isPresent() && vat.isPresent() && total.isPresent()) {
			BigDecimal sum = subtotal.get().add(vat.get());
			BigDecimal diff = sum.subtract(total.get()).abs();
			if (diff.compareTo(tol) > 0) {
				checks.add(check("TOTAL_MISMATCH", BLOCK,
						"Subtotal " + Money.fmt(subtotal.get()) + " + VAT " + Money.fmt(vat.get()) + " = "
								+ Money.fmt(sum) + ", but the total says " + Money.fmt(total.get())
								+ " (difference " + Money.fmt(diff) + ").",
						"subtotal", "vatAmount", "total"));
			}
		}

		// 9: line items add up
		lineItemsMismatch(checks, e, lines, subtotal, vat, total);

		// 10: qty × unit price = line total
		for (int i = 0; i < lines.size(); i++) {
			LineItem li = lines.get(i);
			Optional<BigDecimal> qty = parseQuantity(li.quantity());
			Optional<BigDecimal> unit = Money.parse(li.unitPrice());
			Optional<BigDecimal> lineTotal = Money.parse(li.lineTotal());
			if (qty.isPresent() && unit.isPresent() && lineTotal.isPresent()) {
				BigDecimal product = qty.get().multiply(unit.get()).setScale(2, RoundingMode.HALF_UP);
				if (product.subtract(lineTotal.get()).abs().compareTo(tol) > 0) {
					checks.add(check("LINE_MATH", REVIEW,
							"Line " + (i + 1) + ": " + qty.get().stripTrailingZeros().toPlainString() + " × "
									+ Money.fmt(unit.get()) + " = " + Money.fmt(product)
									+ ", but the line total says " + Money.fmt(lineTotal.get()) + ".",
							lineField(i)));
				}
			}
		}

		// 11: unusual VAT rate
		if (subtotal.isPresent() && vat.isPresent() && subtotal.get().signum() > 0 && vat.get().signum() > 0) {
			BigDecimal rate = vat.get().multiply(HUNDRED).divide(subtotal.get(), 4, RoundingMode.HALF_UP);
			if (!near(rate, 5) && !near(rate, 20)) {
				checks.add(check("VAT_RATE_UNUSUAL", REVIEW,
						"VAT is " + rate.setScale(1, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
								+ "% of the subtotal. UK rates are 0%, 5% or 20%. It may be a mixed-rate invoice.",
						"vatAmount"));
			}
		}

		// 12–13: supplier VAT number
		String vatNumber = val(e.vendorVatNumber());
		if (vat.isPresent() && vat.get().signum() > 0 && vatNumber == null) {
			checks.add(check("MISSING_VAT_NUMBER", REVIEW,
					"VAT is charged but no supplier VAT number is shown.", "vendorVatNumber"));
		}
		if (vatNumber != null
				&& !VAT_NUMBER.matcher(vatNumber.replaceAll("\\s+", "").toUpperCase(Locale.ROOT)).matches()) {
			checks.add(check("VAT_NUMBER_FORMAT", REVIEW,
					"VAT number '" + vatNumber + "' doesn't look like a UK VAT number.", "vendorVatNumber"));
		}

		// 14: ambiguous day/month dates
		dateAmbiguous(checks, "invoiceDate", e.invoiceDate(), invoiceDate);
		dateAmbiguous(checks, "dueDate", e.dueDate(), dueDate);

		// 15–17: date sanity
		if (invoiceDate.isPresent() && invoiceDate.get().isAfter(today)) {
			checks.add(check("DATE_IN_FUTURE", REVIEW,
					"Invoice date " + DateParsing.fmt(invoiceDate.get()) + " is in the future.", "invoiceDate"));
		}
		if (invoiceDate.isPresent() && invoiceDate.get().isBefore(today.minusDays(365))) {
			checks.add(check("DATE_OLD", REVIEW, "Invoice date is more than a year old.", "invoiceDate"));
		}
		if (invoiceDate.isPresent() && dueDate.isPresent() && dueDate.get().isBefore(invoiceDate.get())) {
			checks.add(check("DUE_BEFORE_INVOICE", REVIEW, "Due date is before the invoice date.", "dueDate"));
		}

		// 18: AI wasn't sure
		lowConfidence(checks, "vendorName", e.vendorName());
		lowConfidence(checks, "invoiceNumber", e.invoiceNumber());
		lowConfidence(checks, "invoiceDate", e.invoiceDate());
		lowConfidence(checks, "dueDate", e.dueDate());
		lowConfidence(checks, "subtotal", e.subtotal());
		lowConfidence(checks, "vatAmount", e.vatAmount());
		lowConfidence(checks, "total", e.total());
		for (int i = 0; i < lines.size(); i++) {
			LineItem li = lines.get(i);
			if (!li.edited() && li.confidence() != Confidence.HIGH) {
				checks.add(check("LOW_CONFIDENCE", REVIEW,
						"The AI wasn't sure about line " + (i + 1) + ". Check it against the document.",
						lineField(i)));
			}
		}

		// 19: no line items
		if (lines.isEmpty()) {
			checks.add(check("NO_LINE_ITEMS", REVIEW, "No line items were found."));
		}

		// 20: currency other than GBP
		String currency = val(e.currency());
		if (currency != null && !currency.equalsIgnoreCase("GBP")) {
			checks.add(check("NON_GBP", REVIEW, "Currency is " + currency + ", not GBP.", "currency"));
		}

		// 21: high value
		if (total.isPresent() && total.get().compareTo(highValueThreshold) > 0) {
			checks.add(check("HIGH_VALUE", REVIEW,
					"Total " + Money.fmt(total.get()) + " is over " + Money.fmt(highValueThreshold)
							+ ". A second approver is needed.",
					"total"));
		}

		// 22: no currency shown
		if (currency == null) {
			checks.add(check("CURRENCY_ASSUMED", INFO, "No currency shown. Assumed GBP.", "currency"));
		}

		// 23: optional fields missing
		if (val(e.dueDate()) == null) {
			checks.add(check("OPTIONAL_MISSING", INFO, "No due date found.", "dueDate"));
		}
		if (val(e.subtotal()) == null) {
			checks.add(check("OPTIONAL_MISSING", INFO, "No subtotal found.", "subtotal"));
		}
		if (val(e.vatAmount()) == null) {
			checks.add(check("OPTIONAL_MISSING", INFO, "No VAT amount found.", "vatAmount"));
		}

		// 24: AI notes. REVIEW, not INFO (agreed deviation): in verification the AI rated handwriting and a phone
		// photo HIGH confidence on every field, so its own notes are often the only sign that a human should look.
		for (String note : notes) {
			if (note != null && !note.isBlank()) {
				checks.add(check("AI_NOTE", REVIEW, note));
			}
		}

		return checks;
	}

	private void requireValue(List<Check> checks, String name, Field f) {
		if (val(f) == null) {
			checks.add(check("MISSING_REQUIRED", BLOCK, LABELS.get(name) + " not found.", name));
		}
	}

	private void unreadableAmount(List<Check> checks, String name, String value) {
		if (value != null && Money.parse(value).isEmpty()) {
			checks.add(check("UNREADABLE_AMOUNT", BLOCK,
					LABELS.get(name) + " '" + value + "' could not be read as an amount.", name));
		}
	}

	private void lineItemsMismatch(List<Check> checks, Extraction e, List<LineItem> lines,
			Optional<BigDecimal> subtotal, Optional<BigDecimal> vat, Optional<BigDecimal> total) {
		if (lines.isEmpty()) {
			return;
		}
		BigDecimal sum = BigDecimal.ZERO.setScale(2);
		for (LineItem li : lines) {
			Optional<BigDecimal> lt = Money.parse(li.lineTotal());
			if (lt.isEmpty()) {
				return; // not all line totals parsed
			}
			sum = sum.add(lt.get());
		}
		BigDecimal target;
		String targetText;
		List<String> fields;
		if (subtotal.isPresent()) {
			target = subtotal.get();
			targetText = "the subtotal says";
			fields = List.of("subtotal");
		}
		else if (total.isPresent() && vat.isPresent()) {
			target = total.get().subtract(vat.get());
			targetText = "the total minus VAT is";
			fields = List.of("subtotal", "total");
		}
		else if (total.isPresent() && val(e.vatAmount()) == null) {
			target = total.get();
			targetText = "the total says";
			fields = List.of("subtotal", "total");
		}
		else {
			return;
		}
		BigDecimal diff = sum.subtract(target).abs();
		if (diff.compareTo(tol) > 0) {
			checks.add(new Check("LINE_ITEMS_MISMATCH", BLOCK,
					"Line items add up to " + Money.fmt(sum) + " but " + targetText + " " + Money.fmt(target)
							+ " (difference " + Money.fmt(diff) + ").",
					fields));
		}
	}

	private void dateAmbiguous(List<Check> checks, String name, Field f, Optional<LocalDate> parsed) {
		if (f == null || f.edited() || !DateParsing.isAmbiguous(f.sourceText())) {
			return;
		}
		String message = parsed
				.map(d -> "Date '" + f.sourceText() + "' was read as " + DateParsing.fmt(d)
						+ " (UK day/month order). Please check.")
				.orElse("Date '" + f.sourceText() + "' could be day/month or month/day. Please check.");
		checks.add(check("DATE_AMBIGUOUS", REVIEW, message, name));
	}

	private void lowConfidence(List<Check> checks, String name, Field f) {
		if (f != null && f.value() != null && !f.edited() && f.confidence() != Confidence.HIGH) {
			checks.add(check("LOW_CONFIDENCE", REVIEW,
					"The AI wasn't sure about the " + LABELS.get(name).toLowerCase(Locale.ROOT)
							+ ". Check it against the document.",
					name));
		}
	}

	private static boolean near(BigDecimal rate, int ukRate) {
		return rate.subtract(BigDecimal.valueOf(ukRate)).abs().compareTo(new BigDecimal("0.5")) <= 0;
	}

	private static Optional<BigDecimal> parseQuantity(String text) {
		if (text == null) {
			return Optional.empty();
		}
		String s = text.replace(",", "").replaceAll("\\s+", "");
		return QUANTITY.matcher(s).matches() ? Optional.of(new BigDecimal(s)) : Optional.empty();
	}

	private static String lineField(int i) {
		return "lineItems[" + i + "].lineTotal";
	}

	private static String val(Field f) {
		return f == null ? null : f.value();
	}

	private static Check check(String code, Severity severity, String message, String... fields) {
		return new Check(code, severity, message, List.of(fields));
	}
}
