package com.invoicechecker.check;

import static com.invoicechecker.model.Severity.BLOCK;
import static com.invoicechecker.model.Severity.INFO;
import static com.invoicechecker.model.Severity.REVIEW;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.invoicechecker.config.AppProperties;
import com.invoicechecker.model.Check;
import com.invoicechecker.model.Confidence;
import com.invoicechecker.model.DocumentType;
import com.invoicechecker.model.Extraction;
import com.invoicechecker.model.Field;
import com.invoicechecker.model.LineItem;
import com.invoicechecker.model.Severity;
import com.invoicechecker.model.TaxLine;

/**
 * The plain-Java checks. No AI. Based on BACKEND_SPEC §4, generalised for invoices from any country, with discounts,
 * charges, rounding and tax breakdowns (agreed deviation, see the Deviations log).
 * A field with edited = true never produces LOW_CONFIDENCE or DATE_AMBIGUOUS.
 */
@Service
public class ValidationService {

	private static final Pattern QUANTITY = Pattern.compile("^-?\\d+(\\.\\d+)?$");
	private static final BigDecimal HUNDRED = new BigDecimal("100");
	private static final BigDecimal HALF_POINT = new BigDecimal("0.5");
	private static final BigDecimal TAX_LINE_TOL = new BigDecimal("0.05");
	/** Currency symbols used by more than one currency. */
	private static final Set<String> SHARED_SYMBOLS = Set.of("$", "¥", "kr", "Kr", "kr.");

	private static final Map<String, String> LABELS = Map.ofEntries(
			Map.entry("vendorName", "Vendor name"),
			Map.entry("vendorVatNumber", "Tax number"),
			Map.entry("invoiceNumber", "Invoice number"),
			Map.entry("invoiceDate", "Invoice date"),
			Map.entry("dueDate", "Due date"),
			Map.entry("currency", "Currency"),
			Map.entry("subtotal", "Subtotal"),
			Map.entry("vatAmount", "Tax amount"),
			Map.entry("total", "Total"),
			Map.entry("discount", "Discount"),
			Map.entry("otherCharges", "Other charges"),
			Map.entry("roundingAdjustment", "Rounding"));

	private final BigDecimal tol;
	private final Map<String, BigDecimal> highValueThresholds;
	private final String homeCurrency;
	private final Clock clock;

	public ValidationService(AppProperties props, Clock clock) {
		this.tol = props.moneyTolerance();
		this.highValueThresholds = props.highValueThresholds();
		this.homeCurrency = props.homeCurrency();
		this.clock = clock;
	}

	/** Everything one validation run needs to know about the invoice. */
	private record Ctx(Extraction e, String currency, String country, String taxWord, List<LineItem> lines,
			Optional<BigDecimal> subtotal, Optional<BigDecimal> tax, Optional<BigDecimal> total,
			Optional<BigDecimal> discount, Optional<BigDecimal> charges, Optional<BigDecimal> rounding,
			boolean inclusive) {

		String money(BigDecimal x) {
			return Money.fmt(x, currency);
		}
	}

	public List<Check> validate(Extraction e) {
		List<Check> checks = new ArrayList<>();
		DocumentType type = e.documentType() == null ? DocumentType.OTHER : e.documentType();
		List<LineItem> lines = e.lineItems() == null ? List.of() : e.lineItems();
		List<String> notes = e.aiNotes() == null ? List.of() : e.aiNotes();
		String currency = val(e.currency()) == null ? null : val(e.currency()).toUpperCase(Locale.ROOT);
		String country = TaxRules.country(e).orElse(null);

		Ctx c = new Ctx(e, currency, country, country == null ? "tax" : TaxRules.taxName(country), lines,
				Money.parse(val(e.subtotal())), Money.parse(val(e.vatAmount())), Money.parse(val(e.total())),
				Money.parse(val(e.discount())).map(BigDecimal::abs), Money.parse(val(e.otherCharges())),
				Money.parse(val(e.roundingAdjustment())), Boolean.TRUE.equals(e.pricesIncludeTax()));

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
		multipleInvoices(checks, e);

		// 4: required fields
		requireValue(checks, "vendorName", e.vendorName());
		requireValue(checks, "invoiceNumber", e.invoiceNumber());
		requireValue(checks, "invoiceDate", e.invoiceDate());
		requireValue(checks, "total", e.total());

		// 5: amounts that can't be read
		for (String name : List.of("subtotal", "vatAmount", "total", "discount", "otherCharges", "roundingAdjustment")) {
			unreadableAmount(checks, name, val(fieldByName(e, name)));
		}
		for (int i = 0; i < lines.size(); i++) {
			String lt = lines.get(i).lineTotal();
			if (lt != null && Money.parse(lt).isEmpty()) {
				checks.add(check("UNREADABLE_AMOUNT", BLOCK,
						"Line " + (i + 1) + " total '" + lt + "' could not be read as an amount.", lineField(i)));
			}
		}
		for (TaxLine t : taxLines(e)) {
			if (t.amount() != null && Money.parse(t.amount()).isEmpty()) {
				checks.add(check("UNREADABLE_AMOUNT", BLOCK,
						"Tax line '" + nz(t.label(), "tax") + "' amount '" + t.amount() + "' could not be read.", "vatAmount"));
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
		if (type == DocumentType.INVOICE && c.total().isPresent() && c.total().get().signum() <= 0) {
			checks.add(check("INVALID_TOTAL", BLOCK, "Total must be greater than zero.", "total"));
		}

		// 8–10: arithmetic
		totalMatches(checks, c);
		lineItemsMatch(checks, c);
		lineMath(checks, c);

		// 11: tax breakdown and rates
		taxMatchesLineRates(checks, c);
		taxLinesAddUp(checks, c);
		indiaGstSplit(checks, c);
		taxRates(checks, c, invoiceDate.orElse(null));

		// 12–13: supplier tax number
		taxNumber(checks, c);

		// 14: ambiguous day/month dates
		dateAmbiguous(checks, "invoiceDate", e.invoiceDate(), invoiceDate, country);
		dateAmbiguous(checks, "dueDate", e.dueDate(), dueDate, country);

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

		// 18: AI wasn't sure. Two values are backed by other printed data, so they are not flagged:
		// - the tax total, when it is exactly the sum of the printed tax lines (invoices often print only the lines);
		// - a "$"-style currency the AI decided from the supplier's country, when that country came from the address
		//   or tax number and matches the currency (an INFO note says so instead).
		boolean currencyFromCountry = currencyMatchesCountry(e, currency);
		if (currencyFromCountry) {
			checks.add(check("CURRENCY_FROM_COUNTRY", INFO, "The currency symbol on the invoice was read as " + currency
					+ " because the supplier is in " + TaxRules.inCountry(country) + "."));
		}
		for (String name : List.of("vendorName", "invoiceNumber", "invoiceDate", "dueDate", "currency", "subtotal",
				"vatAmount", "total", "discount")) {
			if ((name.equals("currency") && currencyFromCountry) || (name.equals("vatAmount") && taxBackedByLines(c))) {
				continue;
			}
			lowConfidence(checks, name, fieldByName(e, name));
		}
		// Unsure lines are grouped into one check, so 8 unsure lines don't become 8 warnings.
		List<Integer> unsure = new ArrayList<>();
		for (int i = 0; i < lines.size(); i++) {
			LineItem li = lines.get(i);
			if (!li.edited() && li.confidence() != Confidence.HIGH) {
				unsure.add(i);
			}
		}
		if (unsure.size() == 1) {
			checks.add(check("LOW_CONFIDENCE", REVIEW, "The AI wasn't sure about line " + (unsure.get(0) + 1)
					+ ". Check it against the document.", lineField(unsure.get(0))));
		}
		else if (unsure.size() > 1) {
			String numbers = unsure.stream().map(i -> String.valueOf(i + 1)).collect(Collectors.joining(", "));
			checks.add(new Check("LOW_CONFIDENCE", REVIEW, "The AI wasn't sure about lines " + numbers
					+ ". Check them against the document.", unsure.stream().map(ValidationService::lineField).toList()));
		}

		// 19: no line items
		if (lines.isEmpty()) {
			checks.add(check("NO_LINE_ITEMS", REVIEW, "No line items were found."));
		}

		// 20: currency
		if (currency == null) {
			checks.add(check("CURRENCY_MISSING", REVIEW,
					"No currency is shown on the invoice. Check which currency it is in before deciding.", "currency"));
		}
		else if (homeCurrency != null && !homeCurrency.equals(currency)) {
			checks.add(check("FOREIGN_CURRENCY", REVIEW, "The invoice is in " + currency + ", but you pay in "
					+ homeCurrency + ". Check how the exchange rate will be handled.", "currency"));
		}

		// 21: high value (threshold per currency)
		BigDecimal threshold = currency == null ? null : highValueThresholds.get(currency);
		if (threshold != null && c.total().isPresent() && c.total().get().compareTo(threshold) > 0) {
			checks.add(check("HIGH_VALUE", REVIEW, "Total " + c.money(c.total().get()) + " is over "
					+ c.money(threshold) + ". A second approver is needed.", "total"));
		}

		// 23: optional fields missing
		if (val(e.dueDate()) == null) {
			checks.add(check("OPTIONAL_MISSING", INFO, "No due date found.", "dueDate"));
		}
		if (val(e.subtotal()) == null) {
			checks.add(check("OPTIONAL_MISSING", INFO, "No subtotal found.", "subtotal"));
		}
		if (val(e.vatAmount()) == null) {
			checks.add(check("OPTIONAL_MISSING", INFO, "No " + c.taxWord() + " amount found.", "vatAmount"));
		}

		// 24: AI notes. REVIEW, not INFO (agreed deviation): the AI rated handwriting and a phone photo HIGH
		// confidence on every field in verification, so its own notes are often the only sign a human should look.
		for (String note : notes) {
			if (note != null && !note.isBlank()) {
				checks.add(check("AI_NOTE", REVIEW, note));
			}
		}
		return checks;
	}

	// ------------------------------------------------------------------ document

	/**
	 * Only block "more than one invoice" when two or more different invoice numbers were actually found.
	 * A multi-page invoice that repeats its number on every page is one invoice.
	 */
	private void multipleInvoices(List<Check> checks, Extraction e) {
		Set<String> keys = new LinkedHashSet<>();
		Set<String> shown = new LinkedHashSet<>();
		for (String n : e.invoiceNumbersFound() == null ? List.<String>of() : e.invoiceNumbersFound()) {
			String key = Normalizer.invoiceNumberKey(n);
			if (key != null && keys.add(key)) {
				shown.add(n);
			}
		}
		String list = String.join(", ", shown);
		if (e.multipleInvoices() && keys.size() >= 2) {
			checks.add(check("MULTIPLE_INVOICES", BLOCK,
					"This file contains more than one invoice (" + list + "). Upload them separately."));
		}
		else if (e.multipleInvoices()) {
			checks.add(check("MULTIPLE_INVOICES_DOUBTFUL", INFO, "The AI wondered whether this file holds more than "
					+ "one invoice, but it found only one invoice number, so it is treated as one invoice over several pages."));
		}
		else if (keys.size() >= 2) {
			checks.add(check("MULTIPLE_INVOICE_NUMBERS", REVIEW, "More than one invoice number was found (" + list
					+ "). Check that this file holds only one invoice.", "invoiceNumber"));
		}
	}

	// ------------------------------------------------------------------ arithmetic

	/**
	 * Subtotal [− discount] [+ charges] [+ tax] [+ rounding] = total. Tries the plain sum first, then with the printed
	 * discount and/or charges (some invoices print a subtotal that already includes them), and, if the prices include
	 * tax, without adding the tax again. If a combination needed a discount, charges or rounding to match, an INFO note
	 * shows the clerk the arithmetic. If none matches, the full formula with every printed component is reported.
	 */
	private void totalMatches(List<Check> checks, Ctx c) {
		if (c.subtotal().isEmpty() || c.total().isEmpty() || taxUnreadable(c)) {
			return;
		}
		BigDecimal total = c.total().get();
		for (boolean withTax : c.inclusive() ? List.of(true, false) : List.of(true)) {
			for (int mask = 0; mask < 4; mask++) {
				boolean useD = (mask & 1) == 1, useC = (mask & 2) == 2;
				if ((useD && c.discount().isEmpty()) || (useC && c.charges().isEmpty())) {
					continue;
				}
				if (amount(c, useD, useC, withTax).subtract(total).abs().compareTo(tol) <= 0) {
					boolean plain = !useD && !useC && withTax && c.rounding().isEmpty();
					if (!plain) {
						String included = !withTax && c.tax().isPresent()
								? " (prices already include " + c.taxWord() + " of " + c.money(c.tax().get()) + ")"
								: "";
						checks.add(check("TOTALS_RECONCILED", INFO, "Totals check out: "
								+ formula(c, useD, useC, withTax) + " = total " + c.money(total) + included + "."));
					}
					return;
				}
			}
		}
		boolean withTax = !c.inclusive();
		BigDecimal expected = amount(c, true, true, withTax);
		BigDecimal diff = expected.subtract(total).abs();
		String noTax = withTax && c.tax().isEmpty() ? " (no " + c.taxWord() + " amount shown)" : "";
		List<String> fields = new ArrayList<>(List.of("subtotal", "vatAmount", "total"));
		c.discount().ifPresent(d -> fields.add("discount"));
		c.charges().ifPresent(d -> fields.add("otherCharges"));
		c.rounding().ifPresent(d -> fields.add("roundingAdjustment"));
		checks.add(new Check("TOTAL_MISMATCH", BLOCK, capitalise(formula(c, true, true, withTax)) + " = "
				+ c.money(expected) + noTax + ", but the total says " + c.money(total) + " (difference "
				+ c.money(diff) + ").", fields));
	}

	/** subtotal − discount + charges + tax + rounding, using only the parts asked for that are printed. */
	private static BigDecimal amount(Ctx c, boolean useD, boolean useC, boolean withTax) {
		BigDecimal v = c.subtotal().get();
		if (useD && c.discount().isPresent()) {
			v = v.subtract(c.discount().get());
		}
		if (useC && c.charges().isPresent()) {
			v = v.add(c.charges().get());
		}
		if (withTax && c.tax().isPresent()) {
			v = v.add(c.tax().get());
		}
		return c.rounding().isPresent() ? v.add(c.rounding().get()) : v;
	}

	private static String formula(Ctx c, boolean useD, boolean useC, boolean withTax) {
		StringBuilder f = new StringBuilder("subtotal " + c.money(c.subtotal().get()));
		if (useD) {
			c.discount().ifPresent(d -> f.append(" − discount ").append(c.money(d)));
		}
		if (useC) {
			c.charges().ifPresent(d -> f.append(" + charges ").append(c.money(d)));
		}
		if (withTax) {
			c.tax().ifPresent(t -> f.append(" + ").append(c.taxWord()).append(" ").append(c.money(t)));
		}
		c.rounding().ifPresent(r -> f.append(r.signum() < 0 ? " − rounding " : " + rounding ").append(c.money(r.abs())));
		return f.toString();
	}

	/** Line items add up to the subtotal (allowing for a printed discount / charges), or to the total if no subtotal. */
	private void lineItemsMatch(List<Check> checks, Ctx c) {
		if (c.lines().isEmpty() || taxUnreadable(c)) {
			return;
		}
		BigDecimal running = BigDecimal.ZERO.setScale(2);
		for (LineItem li : c.lines()) {
			Optional<BigDecimal> lt = Money.parse(li.lineTotal());
			if (lt.isEmpty()) {
				return; // not all line totals parsed
			}
			running = running.add(lt.get());
		}
		final BigDecimal sum = running;
		List<BigDecimal> variants = new ArrayList<>();
		variants.add(sum);
		c.discount().ifPresent(d -> variants.add(sum.subtract(d)));
		c.charges().ifPresent(ch -> variants.add(sum.add(ch)));
		if (c.discount().isPresent() && c.charges().isPresent()) {
			variants.add(sum.subtract(c.discount().get()).add(c.charges().get()));
		}
		BigDecimal tax = c.tax().orElse(BigDecimal.ZERO);
		BigDecimal round = c.rounding().orElse(BigDecimal.ZERO);

		List<BigDecimal> targets = new ArrayList<>();
		BigDecimal shownTarget;
		String targetText;
		List<String> fields;
		if (c.subtotal().isPresent()) {
			shownTarget = c.subtotal().get();
			targets.add(shownTarget);
			if (c.inclusive()) {
				targets.add(shownTarget.add(tax)); // lines include tax, subtotal is net
			}
			targetText = "the subtotal says";
			fields = List.of("subtotal");
		}
		else if (c.total().isPresent()) {
			BigDecimal t = c.total().get();
			shownTarget = c.tax().isPresent() ? t.subtract(tax).subtract(round) : t.subtract(round);
			targets.add(shownTarget);
			if (c.inclusive()) {
				targets.add(t.subtract(round));
			}
			targetText = c.tax().isPresent() ? "the total minus " + c.taxWord() + " is" : "the total says";
			fields = List.of("subtotal", "total");
		}
		else {
			return;
		}
		for (BigDecimal v : variants) {
			for (BigDecimal t : targets) {
				if (v.subtract(t).abs().compareTo(tol) <= 0) {
					return;
				}
			}
		}
		BigDecimal best = variants.get(variants.size() - 1);
		BigDecimal diff = sum.subtract(shownTarget).abs();
		String after = best.compareTo(sum) == 0 ? "" : " (" + c.money(best) + " after the printed discount/charges)";
		checks.add(new Check("LINE_ITEMS_MISMATCH", BLOCK, "Line items add up to " + c.money(sum) + after + " but "
				+ targetText + " " + c.money(shownTarget) + " (difference " + c.money(diff) + ").", fields));
	}

	/** qty × unit price [− line discount] [+ tax if prices include tax] = line total. */
	private void lineMath(List<Check> checks, Ctx c) {
		for (int i = 0; i < c.lines().size(); i++) {
			LineItem li = c.lines().get(i);
			Optional<BigDecimal> qty = parseQuantity(li.quantity());
			Optional<BigDecimal> unit = Money.parseExact(li.unitPrice()); // keep 0.045, don't round to 0.05
			Optional<BigDecimal> lineTotal = Money.parse(li.lineTotal());
			if (qty.isEmpty() || unit.isEmpty() || lineTotal.isEmpty()) {
				continue;
			}
			BigDecimal product = qty.get().multiply(unit.get()).setScale(2, RoundingMode.HALF_UP);
			Optional<BigDecimal> discount = lineDiscount(li.discount(), product);
			Optional<BigDecimal> rate = parseQuantity(li.vatRate() == null ? null : li.vatRate().replace("%", ""));
			List<BigDecimal> candidates = new ArrayList<>(List.of(product));
			discount.ifPresent(d -> candidates.add(product.subtract(d)));
			// A discount printed in a "Disc. %" column may come back without its % sign ("10.00"): try it as a percentage too.
			lineDiscountAsPercent(li.discount(), product).ifPresent(d -> candidates.add(product.subtract(d)));
			if (c.inclusive() && rate.isPresent()) {
				for (BigDecimal base : List.copyOf(candidates)) {
					candidates.add(base.multiply(BigDecimal.ONE.add(rate.get().divide(HUNDRED)))
							.setScale(2, RoundingMode.HALF_UP));
				}
			}
			boolean ok = candidates.stream().anyMatch(v -> v.subtract(lineTotal.get()).abs().compareTo(tol) <= 0);
			if (!ok) {
				String disc = discount.map(d -> " − discount " + c.money(d)).orElse("");
				BigDecimal shown = discount.map(product::subtract).orElse(product);
				checks.add(check("LINE_MATH", REVIEW,
						"Line " + (i + 1) + ": " + qty.get().stripTrailingZeros().toPlainString() + " × "
								+ c.money(unit.get()) + disc + " = " + c.money(shown) + ", but the line total says "
								+ c.money(lineTotal.get()) + ".",
						lineField(i)));
			}
		}
	}

	private static Optional<BigDecimal> lineDiscount(String raw, BigDecimal product) {
		if (raw == null || raw.isBlank()) {
			return Optional.empty();
		}
		String s = raw.trim();
		if (s.endsWith("%")) {
			return parseQuantity(s.substring(0, s.length() - 1).trim())
					.map(p -> product.multiply(p).divide(HUNDRED, 2, RoundingMode.HALF_UP));
		}
		return Money.parse(s).map(BigDecimal::abs);
	}

	private static Optional<BigDecimal> lineDiscountAsPercent(String raw, BigDecimal product) {
		if (raw == null || raw.isBlank() || raw.trim().endsWith("%")) {
			return Optional.empty();
		}
		return parseQuantity(raw.trim())
				.filter(p -> p.signum() > 0 && p.compareTo(HUNDRED) <= 0)
				.map(p -> product.multiply(p).divide(HUNDRED, 2, RoundingMode.HALF_UP));
	}

	// ------------------------------------------------------------------ tax

	/**
	 * When every line prints a tax rate, the lines must produce the tax amount: Σ line total × rate (or the tax part of
	 * a tax-inclusive line), allowing for a document discount spread over the lines, taxed charges and per-line rounding.
	 */
	private void taxMatchesLineRates(List<Check> checks, Ctx c) {
		if (c.tax().isEmpty() || c.lines().isEmpty()) {
			return;
		}
		BigDecimal expected = BigDecimal.ZERO;
		BigDecimal linesSum = BigDecimal.ZERO;
		BigDecimal maxRate = BigDecimal.ZERO;
		Set<String> rates = new LinkedHashSet<>();
		for (LineItem li : c.lines()) {
			Optional<BigDecimal> lt = Money.parse(li.lineTotal());
			Optional<BigDecimal> rate = parseQuantity(li.vatRate() == null ? null : li.vatRate().replace("%", ""));
			if (lt.isEmpty() || rate.isEmpty()) {
				return; // only when every line has a rate
			}
			BigDecimal r = rate.get();
			BigDecimal part = c.inclusive()
					? lt.get().multiply(r).divide(HUNDRED.add(r), 6, RoundingMode.HALF_UP)
					: lt.get().multiply(r).divide(HUNDRED, 6, RoundingMode.HALF_UP);
			expected = expected.add(part);
			linesSum = linesSum.add(lt.get());
			maxRate = maxRate.max(r);
			rates.add(r.stripTrailingZeros().toPlainString() + "%");
		}
		BigDecimal lineTol = tol.add(new BigDecimal("0.01").multiply(BigDecimal.valueOf(c.lines().size())));
		List<BigDecimal> candidates = new ArrayList<>(List.of(expected));
		if (c.discount().isPresent() && linesSum.signum() > 0) {
			candidates.add(expected.multiply(linesSum.subtract(c.discount().get())).divide(linesSum, 6, RoundingMode.HALF_UP));
		}
		if (c.charges().isPresent()) {
			BigDecimal chargeTax = c.charges().get().multiply(maxRate).divide(HUNDRED, 6, RoundingMode.HALF_UP);
			for (BigDecimal k : List.copyOf(candidates)) {
				candidates.add(k.add(chargeTax));
			}
		}
		BigDecimal tax = c.tax().get();
		if (candidates.stream().anyMatch(k -> k.subtract(tax).abs().compareTo(lineTol) <= 0)) {
			return;
		}
		BigDecimal shown = expected.setScale(2, RoundingMode.HALF_UP);
		checks.add(check("TAX_AMOUNT_MISMATCH", REVIEW, "The line items' rates (" + String.join(", ", rates) + ") give "
				+ c.taxWord() + " of " + c.money(shown) + ", but the " + c.taxWord() + " amount says " + c.money(tax)
				+ " (difference " + c.money(shown.subtract(tax).abs()) + ").", "vatAmount"));
	}

	/** True when the tax total is exactly the sum of the printed tax lines. */
	private boolean taxBackedByLines(Ctx c) {
		List<TaxLine> lines = taxLines(c.e());
		if (lines.isEmpty() || c.tax().isEmpty()) {
			return false;
		}
		BigDecimal sum = BigDecimal.ZERO;
		for (TaxLine t : lines) {
			Optional<BigDecimal> a = Money.parse(t.amount());
			if (a.isEmpty()) {
				return false;
			}
			sum = sum.add(a.get());
		}
		return sum.subtract(c.tax().get()).abs().compareTo(tol) <= 0;
	}

	/**
	 * True when the AI was unsure about a currency only because the symbol is shared ("$"), and the supplier's country,
	 * taken from its address or tax number (not from the currency itself), uses that currency.
	 */
	private static boolean currencyMatchesCountry(Extraction e, String currency) {
		if (currency == null || e.currency() == null || e.currency().confidence() == Confidence.HIGH
				|| e.currency().edited()) {
			return false;
		}
		// The symbol from the currency's source text, else from the printed total / subtotal ("$1,072.50" → "$").
		String symbol = symbolOf(e.currency());
		if (!SHARED_SYMBOLS.contains(symbol)) {
			symbol = symbolOf(e.total());
		}
		if (!SHARED_SYMBOLS.contains(symbol)) {
			symbol = symbolOf(e.subtotal());
		}
		if (!SHARED_SYMBOLS.contains(symbol)) {
			return false; // only symbols used by several currencies
		}
		Optional<String> country = TaxRules.countryWithoutCurrency(e);
		return country.isPresent() && country.get().equals(TaxRules.currencyCountry(currency));
	}

	/** The currency symbol in a field's source text: the whole text if it is just a symbol, else the first symbol in it. */
	private static String symbolOf(Field f) {
		if (f == null || f.sourceText() == null) {
			return "";
		}
		String bare = f.sourceText().replaceAll("[\\s0-9.,()\\-]", "");
		if (SHARED_SYMBOLS.contains(bare)) {
			return bare;
		}
		java.util.regex.Matcher m = Pattern.compile("[$¥£€₹]").matcher(f.sourceText());
		return m.find() ? m.group() : bare;
	}

	private static boolean taxUnreadable(Ctx c) {
		return val(c.e().vatAmount()) != null && c.tax().isEmpty();
	}

	private void taxLinesAddUp(List<Check> checks, Ctx c) {
		List<TaxLine> lines = taxLines(c.e());
		if (lines.isEmpty()) {
			return;
		}
		BigDecimal sum = BigDecimal.ZERO.setScale(2);
		boolean allParsed = true;
		for (TaxLine t : lines) {
			Optional<BigDecimal> amount = Money.parse(t.amount());
			if (amount.isEmpty()) {
				allParsed = false;
				continue;
			}
			sum = sum.add(amount.get());
			Optional<BigDecimal> rate = parseQuantity(t.rate() == null ? null : t.rate().replace("%", ""));
			Optional<BigDecimal> base = Money.parse(t.taxableAmount());
			if (rate.isPresent() && base.isPresent()) {
				BigDecimal expected = base.get().multiply(rate.get()).divide(HUNDRED, 2, RoundingMode.HALF_UP);
				if (expected.subtract(amount.get()).abs().compareTo(TAX_LINE_TOL) > 0) {
					checks.add(check("TAX_LINE_MATH", REVIEW, nz(t.label(), "Tax") + " "
							+ rate.get().stripTrailingZeros().toPlainString() + "% of " + c.money(base.get()) + " is "
							+ c.money(expected) + ", but the invoice shows " + c.money(amount.get()) + ".", "vatAmount"));
				}
			}
		}
		if (allParsed && c.tax().isPresent() && sum.subtract(c.tax().get()).abs().compareTo(tol) > 0) {
			checks.add(check("TAX_LINES_MISMATCH", REVIEW, "The tax lines add up to " + c.money(sum)
					+ ", but the " + c.taxWord() + " total says " + c.money(c.tax().get()) + ".", "vatAmount"));
		}
	}

	/** India: CGST and SGST/UTGST are equal halves; IGST is never charged together with them. */
	private void indiaGstSplit(List<Check> checks, Ctx c) {
		Optional<BigDecimal> cgst = taxAmount(c.e(), "CGST");
		Optional<BigDecimal> sgst = taxAmount(c.e(), "SGST").or(() -> taxAmount(c.e(), "UTGST"));
		Optional<BigDecimal> igst = taxAmount(c.e(), "IGST");
		if (cgst.isPresent() && sgst.isPresent() && cgst.get().subtract(sgst.get()).abs().compareTo(tol) > 0) {
			checks.add(check("GST_SPLIT_MISMATCH", REVIEW, "CGST (" + c.money(cgst.get()) + ") and SGST ("
					+ c.money(sgst.get()) + ") should be two equal halves of the GST.", "vatAmount"));
		}
		if (igst.isPresent() && (cgst.isPresent() || sgst.isPresent())) {
			checks.add(check("GST_MIXED", REVIEW, "The invoice charges both IGST and CGST/SGST. A supply is either "
					+ "within one state (CGST + SGST) or between states (IGST), not both.", "vatAmount"));
		}
	}

	private void taxRates(List<Check> checks, Ctx c, LocalDate invoiceDate) {
		if (c.tax().isEmpty() || c.tax().get().signum() <= 0) {
			return;
		}
		Optional<List<BigDecimal>> allowed = TaxRules.standardRates(c.country(), invoiceDate);
		if (allowed.isEmpty()) {
			String why = c.country() == null
					? "The supplier's country couldn't be identified, so the tax rate wasn't compared with national rates."
					: "US".equals(c.country())
							? "US sales tax rates vary by state and city, so the rate itself wasn't checked."
							: "Standard tax rates for " + TaxRules.countryName(c.country()) + " aren't in this tool, "
									+ "so the rate itself wasn't checked.";
			checks.add(check("TAX_RATE_NOT_CHECKED", INFO, why + " The tax arithmetic was checked."));
			return;
		}
		String where = TaxRules.inCountry(c.country());
		String list = allowed.get().stream().map(r -> r.stripTrailingZeros().toPlainString() + "%")
				.collect(Collectors.joining(", "));
		String standard = "Standard " + c.taxWord() + " rates in " + where + " are " + list + ".";

		// Printed rates: tax lines (CGST/SGST/UTGST are half the GST rate) and line-item rates.
		Set<BigDecimal> printed = new LinkedHashSet<>();
		for (TaxLine t : taxLines(c.e())) {
			parseQuantity(t.rate() == null ? null : t.rate().replace("%", "")).ifPresent(r -> {
				String label = t.label() == null ? "" : t.label().toUpperCase(Locale.ROOT);
				boolean half = label.contains("CGST") || label.contains("SGST") || label.contains("UTGST");
				printed.add((half ? r.multiply(new BigDecimal("2")) : r).stripTrailingZeros());
			});
		}
		for (LineItem li : c.lines()) {
			parseQuantity(li.vatRate() == null ? null : li.vatRate().replace("%", ""))
					.ifPresent(r -> printed.add(r.stripTrailingZeros()));
		}
		if (!printed.isEmpty()) {
			for (BigDecimal r : printed) {
				if (allowed.get().stream().noneMatch(a -> a.compareTo(r) == 0)) {
					checks.add(check("TAX_RATE_UNUSUAL", REVIEW, r.stripTrailingZeros().toPlainString()
							+ "% isn't a standard rate. " + standard, "vatAmount"));
				}
			}
			return;
		}
		// No rate printed: compare the effective rate (tax ÷ taxable amount) with the standard rates.
		if (c.subtotal().isEmpty() || c.subtotal().get().signum() <= 0) {
			return;
		}
		List<BigDecimal> bases = new ArrayList<>(List.of(c.subtotal().get()));
		c.discount().ifPresent(d -> bases.add(c.subtotal().get().subtract(d)));
		BigDecimal rate = null;
		for (BigDecimal base : bases) {
			if (base.signum() <= 0) {
				continue;
			}
			BigDecimal r = c.tax().get().multiply(HUNDRED).divide(base, 4, RoundingMode.HALF_UP);
			if (allowed.get().stream().anyMatch(a -> a.subtract(r).abs().compareTo(HALF_POINT) <= 0)) {
				return;
			}
			rate = rate == null ? r : rate;
		}
		if (rate != null) {
			checks.add(check("TAX_RATE_UNUSUAL", REVIEW, capitalise(c.taxWord()) + " is "
					+ rate.setScale(1, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + "% of the subtotal. "
					+ standard + " It may be a mixed-rate invoice.", "vatAmount"));
		}
	}

	private void taxNumber(List<Check> checks, Ctx c) {
		String id = val(c.e().vendorVatNumber());
		String name = TaxRules.taxIdName(c.country());
		if (id == null) {
			if (c.tax().isPresent() && c.tax().get().signum() > 0 && !"US".equals(c.country())) {
				checks.add(check("MISSING_TAX_ID", REVIEW, capitalise(c.taxWord()) + " is charged but no supplier "
						+ name + " is shown.", "vendorVatNumber"));
			}
			return;
		}
		switch (TaxRules.checkTaxId(c.country(), id)) {
			case BAD_FORMAT -> checks.add(check("TAX_ID_FORMAT", REVIEW, capitalise(name) + " '" + id
					+ "' doesn't look like a valid " + TaxRules.countryName(c.country()) + " " + name + " ("
					+ TaxRules.taxIdFormat(c.country()) + ").", "vendorVatNumber"));
			case BAD_CHECK_DIGIT -> checks.add(check("TAX_ID_CHECK_DIGIT", REVIEW, capitalise(name) + " '" + id
					+ "' fails its check-digit test, so it may be mistyped or invented. Check it on the official register.",
					"vendorVatNumber"));
			default -> {
			}
		}
	}

	// ------------------------------------------------------------------ fields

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

	private void dateAmbiguous(List<Check> checks, String name, Field f, Optional<LocalDate> parsed, String country) {
		if (f == null || f.edited() || !DateParsing.isAmbiguous(f.sourceText())) {
			return;
		}
		String order = country == null
				? "day/month order; the supplier's country isn't known"
				: TaxRules.monthFirst(country)
						? "month/day order, as usual in " + TaxRules.inCountry(country)
						: "day/month order, as usual in " + TaxRules.inCountry(country);
		String message = parsed
				.map(d -> "Date '" + f.sourceText() + "' was read as " + DateParsing.fmt(d) + " (" + order
						+ "). Please check.")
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

	// ------------------------------------------------------------------ helpers

	private static Field fieldByName(Extraction e, String name) {
		return switch (name) {
			case "vendorName" -> e.vendorName();
			case "vendorVatNumber" -> e.vendorVatNumber();
			case "invoiceNumber" -> e.invoiceNumber();
			case "invoiceDate" -> e.invoiceDate();
			case "dueDate" -> e.dueDate();
			case "currency" -> e.currency();
			case "subtotal" -> e.subtotal();
			case "vatAmount" -> e.vatAmount();
			case "total" -> e.total();
			case "discount" -> e.discount();
			case "otherCharges" -> e.otherCharges();
			case "roundingAdjustment" -> e.roundingAdjustment();
			default -> null;
		};
	}

	private static List<TaxLine> taxLines(Extraction e) {
		return e.taxLines() == null ? List.of() : e.taxLines().stream().filter(t -> t != null).toList();
	}

	private static Optional<BigDecimal> taxAmount(Extraction e, String label) {
		return taxLines(e).stream()
				.filter(t -> t.label() != null && t.label().toUpperCase(Locale.ROOT).contains(label))
				.map(t -> Money.parse(t.amount()))
				.flatMap(Optional::stream)
				.reduce(BigDecimal::add);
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

	private static String nz(String s, String fallback) {
		return s == null || s.isBlank() ? fallback : s;
	}

	private static String capitalise(String s) {
		return s == null || s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
	}

	private static Check check(String code, Severity severity, String message, String... fields) {
		return new Check(code, severity, message, List.of(fields));
	}
}
