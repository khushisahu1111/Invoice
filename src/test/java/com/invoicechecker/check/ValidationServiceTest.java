package com.invoicechecker.check;

import static com.invoicechecker.TestExtractions.clean;
import static com.invoicechecker.TestExtractions.field;
import static com.invoicechecker.TestExtractions.high;
import static com.invoicechecker.TestExtractions.line;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.invoicechecker.TestExtractions;
import com.invoicechecker.config.AppProperties;
import com.invoicechecker.model.Check;
import com.invoicechecker.model.Confidence;
import com.invoicechecker.model.DocumentType;
import com.invoicechecker.model.Extraction;
import com.invoicechecker.model.Field;
import com.invoicechecker.model.LineItem;
import com.invoicechecker.model.Severity;

class ValidationServiceTest {

	/** "Today" is fixed at 29 November 2026 (Europe/London). */
	private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-29T12:00:00Z"), ZoneId.of("Europe/London"));

	private final ValidationService service = new ValidationService(
			new AppProperties(new AppProperties.Gemini("", "test-model", "http://localhost", 5),
					new BigDecimal("10000.00"), 365, new BigDecimal("0.02")),
			CLOCK);

	private List<Check> validate(TestExtractions b) {
		return service.validate(b.build());
	}

	private static List<String> codes(List<Check> checks) {
		return checks.stream().map(Check::code).toList();
	}

	private static Check only(List<Check> checks, String code) {
		List<Check> found = checks.stream().filter(c -> c.code().equals(code)).toList();
		assertThat(found).as("exactly one %s in %s", code, codes(checks)).hasSize(1);
		return found.get(0);
	}

	@Test
	void cleanInvoiceGivesNoChecksAtAll() {
		assertThat(validate(clean())).isEmpty();
	}

	@Test
	void checksComeOutInRuleOrder() {
		List<Check> checks = validate(clean()
				.withDocumentType(DocumentType.OTHER)
				.withInvoiceNumber(Field.missing())
				.withTotal("310.00")
				.withCurrency(Field.missing())
				.withAiNotes(List.of("page appears rotated")));

		assertThat(codes(checks)).containsExactly(
				"NOT_AN_INVOICE", "MISSING_REQUIRED", "TOTAL_MISMATCH", "CURRENCY_ASSUMED", "AI_NOTE");
	}

	@Nested
	class Rule1to3DocumentType {

		@Test
		void notAnInvoice() {
			Check c = only(validate(clean().withDocumentType(DocumentType.OTHER)), "NOT_AN_INVOICE");
			assertThat(c.severity()).isEqualTo(Severity.BLOCK);
			assertThat(c.message()).isEqualTo("This doesn't look like an invoice.");
		}

		@Test
		void nullDocumentTypeIsTreatedAsNotAnInvoice() {
			assertThat(codes(validate(clean().withDocumentType(null)))).contains("NOT_AN_INVOICE");
		}

		@Test
		void creditNoteIsBlockedButNotInvalidTotal() {
			List<Check> checks = validate(clean().withDocumentType(DocumentType.CREDIT_NOTE)
					.withLineItems(List.of(line("Refund", "1", "-50.00", "-50.00")))
					.withAmounts("-50.00", "-10.00", "-60.00"));

			assertThat(only(checks, "CREDIT_NOTE").severity()).isEqualTo(Severity.BLOCK);
			assertThat(codes(checks)).doesNotContain("INVALID_TOTAL");
		}

		@Test
		void multipleInvoices() {
			Check c = only(validate(clean().withMultipleInvoices(true)), "MULTIPLE_INVOICES");
			assertThat(c.severity()).isEqualTo(Severity.BLOCK);
		}
	}

	@Nested
	class Rule4MissingRequired {

		@ParameterizedTest
		@CsvSource({
				"vendorName, Vendor name not found.",
				"invoiceNumber, Invoice number not found.",
				"invoiceDate, Invoice date not found.",
				"total, Total not found.",
		})
		void eachRequiredFieldGivesOneBlock(String name, String message) {
			Check c = only(validate(clean().with(name, Field.missing())), "MISSING_REQUIRED");
			assertThat(c.severity()).isEqualTo(Severity.BLOCK);
			assertThat(c.message()).isEqualTo(message);
			assertThat(c.fields()).containsExactly(name);
		}

		@Test
		void oneCheckPerMissingField() {
			List<Check> checks = validate(clean().withVendorName(Field.missing()).withInvoiceNumber(Field.missing()));
			assertThat(codes(checks)).containsExactly("MISSING_REQUIRED", "MISSING_REQUIRED");
		}

		@Test
		void nullFieldObjectCountsAsMissing() {
			assertThat(codes(validate(clean().withVendorName(null)))).containsExactly("MISSING_REQUIRED");
		}
	}

	@Nested
	class Rule5UnreadableAmount {

		@Test
		void total() {
			Check c = only(validate(clean().withTotal("£1,2O0")), "UNREADABLE_AMOUNT");
			assertThat(c.severity()).isEqualTo(Severity.BLOCK);
			assertThat(c.message()).isEqualTo("Total '£1,2O0' could not be read as an amount.");
			assertThat(c.fields()).containsExactly("total");
		}

		@ParameterizedTest
		@ValueSource(strings = { "subtotal", "vatAmount" })
		void subtotalAndVat(String name) {
			Check c = only(validate(clean().with(name, high("fifty"))), "UNREADABLE_AMOUNT");
			assertThat(c.fields()).containsExactly(name);
		}

		@Test
		void lineTotal() {
			Check c = only(validate(clean().withLineItems(List.of(
					line("A", "10", "18.50", "185.00"),
					line("B", "1", "45.00", "4S.00"),
					line("C", "4", "5.00", "20.00")))), "UNREADABLE_AMOUNT");
			assertThat(c.message()).isEqualTo("Line 2 total '4S.00' could not be read as an amount.");
			assertThat(c.fields()).containsExactly("lineItems[1].lineTotal");
		}
	}

	@Nested
	class Rule6UnreadableDate {

		@Test
		void invoiceDateBlocks() {
			Check c = only(validate(clean().withInvoiceDate("32/13/2026")), "UNREADABLE_DATE");
			assertThat(c.severity()).isEqualTo(Severity.BLOCK);
			assertThat(c.fields()).containsExactly("invoiceDate");
		}

		@Test
		void dueDateNeedsReview() {
			Check c = only(validate(clean().withDueDate("next Tuesday")), "UNREADABLE_DATE");
			assertThat(c.severity()).isEqualTo(Severity.REVIEW);
			assertThat(c.fields()).containsExactly("dueDate");
		}
	}

	@Nested
	class Rule7InvalidTotal {

		@ParameterizedTest
		@ValueSource(strings = { "0.00", "-300.00" })
		void zeroOrNegativeTotalOnInvoice(String total) {
			Check c = only(validate(clean().withTotal(total)), "INVALID_TOTAL");
			assertThat(c.severity()).isEqualTo(Severity.BLOCK);
			assertThat(c.message()).isEqualTo("Total must be greater than zero.");
		}
	}

	@Nested
	class Rule8TotalMismatch {

		@Test
		void messageMatchesSpec() {
			Check c = only(validate(clean()
					.withLineItems(List.of(line("Service", "1", "100.00", "100.00")))
					.withAmounts("100.00", "20.00", "125.00")), "TOTAL_MISMATCH");
			assertThat(c.severity()).isEqualTo(Severity.BLOCK);
			assertThat(c.message()).isEqualTo(
					"Subtotal £100.00 + VAT £20.00 = £120.00, but the total says £125.00 (difference £5.00).");
			assertThat(c.fields()).containsExactly("subtotal", "vatAmount", "total");
		}

		@ParameterizedTest
		@ValueSource(strings = { "300.02", "299.98" })
		void differenceOfTwoPencePasses(String total) {
			assertThat(codes(validate(clean().withTotal(total)))).doesNotContain("TOTAL_MISMATCH");
		}

		@ParameterizedTest
		@ValueSource(strings = { "300.03", "299.97" })
		void differenceOfThreePenceFails(String total) {
			assertThat(codes(validate(clean().withTotal(total)))).contains("TOTAL_MISMATCH");
		}

		@Test
		void skippedWhenAnAmountIsMissing() {
			assertThat(codes(validate(clean().withVatAmount(Field.missing()).withTotal("999.00"))))
					.doesNotContain("TOTAL_MISMATCH");
		}
	}

	@Nested
	class Rule9LineItemsMismatch {

		@Test
		void againstSubtotal() {
			Check c = only(validate(clean().withAmounts("1200.00", "240.00", "1440.00")), "LINE_ITEMS_MISMATCH");
			assertThat(c.severity()).isEqualTo(Severity.BLOCK);
			assertThat(c.message()).isEqualTo(
					"Line items add up to £250.00 but the subtotal says £1,200.00 (difference £950.00).");
			assertThat(c.fields()).containsExactly("subtotal");
		}

		@Test
		void differenceOfTwoPencePasses() {
			assertThat(codes(validate(clean().withAmounts("250.02", "50.00", "300.02"))))
					.doesNotContain("LINE_ITEMS_MISMATCH");
		}

		@Test
		void differenceOfThreePenceFails() {
			assertThat(codes(validate(clean().withAmounts("250.03", "50.00", "300.03"))))
					.contains("LINE_ITEMS_MISMATCH");
		}

		@Test
		void fallsBackToTotalMinusVatWhenNoSubtotal() {
			Check c = only(validate(clean().withSubtotal(Field.missing()).withTotal("310.00")), "LINE_ITEMS_MISMATCH");
			assertThat(c.message()).isEqualTo(
					"Line items add up to £250.00 but the total minus VAT is £260.00 (difference £10.00).");
			assertThat(c.fields()).containsExactly("subtotal", "total");
		}

		@Test
		void fallsBackToTotalWhenNoSubtotalAndNoVat() {
			Check c = only(validate(clean().withSubtotal(Field.missing()).withVatAmount(Field.missing())
					.withTotal("260.00")), "LINE_ITEMS_MISMATCH");
			assertThat(c.message()).isEqualTo(
					"Line items add up to £250.00 but the total says £260.00 (difference £10.00).");
		}

		@Test
		void totalOnlyThatMatchesPasses() {
			assertThat(codes(validate(clean().withSubtotal(Field.missing()).withVatAmount(Field.missing())
					.withTotal("250.00")))).doesNotContain("LINE_ITEMS_MISMATCH");
		}

		@Test
		void skippedWhenALineTotalIsMissing() {
			LineItem noTotal = new LineItem("Delivery", "1", null, "20", null, Confidence.HIGH, false);
			assertThat(codes(validate(clean().withLineItems(List.of(line("A", "1", "10.00", "10.00"), noTotal)))))
					.doesNotContain("LINE_ITEMS_MISMATCH");
		}

		@Test
		void skippedWhenNoSubtotalAndVatUnreadable() {
			assertThat(codes(validate(clean().withSubtotal(Field.missing()).withVatAmount("??").withTotal("999.00"))))
					.doesNotContain("LINE_ITEMS_MISMATCH");
		}

		@Test
		void skippedWithoutLineItems() {
			assertThat(codes(validate(clean().withLineItems(List.of())))).doesNotContain("LINE_ITEMS_MISMATCH");
		}
	}

	@Nested
	class Rule10LineMath {

		@Test
		void messageMatchesSpec() {
			Check c = only(validate(clean()
					.withLineItems(List.of(
							line("A", "10", "18.50", "185.00"),
							line("B", "1", "45.00", "45.00"),
							line("C", "2", "15.00", "35.00")))
					.withAmounts("265.00", "53.00", "318.00")), "LINE_MATH");
			assertThat(c.severity()).isEqualTo(Severity.REVIEW);
			assertThat(c.message()).isEqualTo("Line 3: 2 × £15.00 = £30.00, but the line total says £35.00.");
			assertThat(c.fields()).containsExactly("lineItems[2].lineTotal");
		}

		@Test
		void differenceOfTwoPencePasses() {
			assertThat(codes(validate(clean().withLineItems(List.of(line("Pens", "4", "5.00", "20.02"))))))
					.doesNotContain("LINE_MATH");
		}

		@Test
		void differenceOfThreePenceFails() {
			assertThat(codes(validate(clean().withLineItems(List.of(line("Pens", "4", "5.00", "20.03"))))))
					.contains("LINE_MATH");
		}

		@Test
		void decimalQuantityWorks() {
			assertThat(codes(validate(clean().withLineItems(List.of(line("Labour", "2.5", "40.00", "100.00"))))))
					.doesNotContain("LINE_MATH");
		}
	}

	@Nested
	class Rule11VatRateUnusual {

		@Test
		void seventeenAndAHalfPercent() {
			Check c = only(validate(clean().withAmounts("250.00", "43.75", "293.75")), "VAT_RATE_UNUSUAL");
			assertThat(c.severity()).isEqualTo(Severity.REVIEW);
			assertThat(c.message()).isEqualTo(
					"VAT is 17.5% of the subtotal. UK rates are 0%, 5% or 20%. It may be a mixed-rate invoice.");
			assertThat(c.fields()).containsExactly("vatAmount");
		}

		@ParameterizedTest
		@CsvSource({ "12.50, 262.50", "51.00, 301.00", "48.75, 298.75", "0.00, 250.00" })
		void fivePercentTwentyPercentWithinHalfAPointAndZeroPass(String vat, String total) {
			// 5%, 20.4%, 19.5%, 0%
			assertThat(codes(validate(clean().withAmounts("250.00", vat, total)))).doesNotContain("VAT_RATE_UNUSUAL");
		}

		@Test
		void justOutsideHalfAPointFails() {
			// 51.50 / 250 = 20.6%
			assertThat(codes(validate(clean().withAmounts("250.00", "51.50", "301.50")))).contains("VAT_RATE_UNUSUAL");
		}
	}

	@Nested
	class Rule12and13VatNumber {

		@Test
		void missingVatNumberWhenVatCharged() {
			Check c = only(validate(clean().withVendorVatNumber(Field.missing())), "MISSING_VAT_NUMBER");
			assertThat(c.severity()).isEqualTo(Severity.REVIEW);
			assertThat(c.fields()).containsExactly("vendorVatNumber");
		}

		@Test
		void noVatChargedNoVatNumberIsFine() {
			assertThat(codes(validate(clean().withVendorVatNumber(Field.missing())
					.withAmounts("250.00", "0.00", "250.00")))).doesNotContain("MISSING_VAT_NUMBER");
		}

		@Test
		void badFormat() {
			Check c = only(validate(clean().withVendorVatNumber(high("GB12 345"))), "VAT_NUMBER_FORMAT");
			assertThat(c.severity()).isEqualTo(Severity.REVIEW);
			assertThat(c.message()).isEqualTo("VAT number 'GB12 345' doesn't look like a UK VAT number.");
		}

		@ParameterizedTest
		@ValueSource(strings = { "GB 123 4567 89", "123456789", "gb123456789", "GB123456789012", "123 4567 89 012" })
		void goodFormats(String number) {
			assertThat(codes(validate(clean().withVendorVatNumber(high(number))))).doesNotContain("VAT_NUMBER_FORMAT");
		}
	}

	@Nested
	class Rule14DateAmbiguous {

		@Test
		void ambiguousInvoiceDate() {
			Check c = only(validate(clean()
					.withInvoiceDate(field("2026-04-03", Confidence.HIGH, "03/04/2026", false))
					.withDueDate(field("2026-05-03", Confidence.HIGH, "03 May 2026", false))), "DATE_AMBIGUOUS");
			assertThat(c.severity()).isEqualTo(Severity.REVIEW);
			assertThat(c.message()).isEqualTo(
					"Date '03/04/2026' was read as 3 April 2026 (UK day/month order). Please check.");
			assertThat(c.fields()).containsExactly("invoiceDate");
		}

		@Test
		void ambiguousDueDate() {
			Check c = only(validate(clean()
					.withDueDate(field("2026-12-11", Confidence.HIGH, "11/12/2026", false))), "DATE_AMBIGUOUS");
			assertThat(c.fields()).containsExactly("dueDate");
		}

		@Test
		void editedDateIsNotFlagged() {
			assertThat(codes(validate(clean()
					.withInvoiceDate(field("2026-04-03", Confidence.HIGH, "03/04/2026", true)))))
					.doesNotContain("DATE_AMBIGUOUS");
		}

		@Test
		void unambiguousNumericDateIsNotFlagged() {
			assertThat(codes(validate(clean()
					.withInvoiceDate(field("2026-11-16", Confidence.HIGH, "16/11/2026", false)))))
					.doesNotContain("DATE_AMBIGUOUS");
		}
	}

	@Nested
	class Rule15to17DateSanity {

		@Test
		void invoiceDateInFuture() {
			Check c = only(validate(clean().withInvoiceDate("2027-01-01").withDueDate("2027-01-31")), "DATE_IN_FUTURE");
			assertThat(c.severity()).isEqualTo(Severity.REVIEW);
			assertThat(c.message()).isEqualTo("Invoice date 1 January 2027 is in the future.");
		}

		@Test
		void todayIsNotInFuture() {
			assertThat(codes(validate(clean().withInvoiceDate("2026-11-29")))).doesNotContain("DATE_IN_FUTURE");
		}

		@Test
		void moreThanAYearOld() {
			// today − 365 days = 2025-11-29, so 2025-11-28 is too old
			Check c = only(validate(clean().withInvoiceDate("2025-11-28")), "DATE_OLD");
			assertThat(c.severity()).isEqualTo(Severity.REVIEW);
		}

		@Test
		void exactlyAYearOldIsFine() {
			assertThat(codes(validate(clean().withInvoiceDate("2025-11-29")))).doesNotContain("DATE_OLD");
		}

		@Test
		void dueBeforeInvoice() {
			Check c = only(validate(clean().withDueDate("2026-11-10")), "DUE_BEFORE_INVOICE");
			assertThat(c.severity()).isEqualTo(Severity.REVIEW);
			assertThat(c.fields()).containsExactly("dueDate");
		}
	}

	@Nested
	class Rule18LowConfidence {

		@ParameterizedTest
		@CsvSource({
				"vendorName, MEDIUM", "invoiceNumber, LOW", "invoiceDate, MEDIUM", "dueDate, LOW",
				"subtotal, MEDIUM", "vatAmount, LOW", "total, MEDIUM",
		})
		void eachWatchedFieldBelowHigh(String name, Confidence confidence) {
			Extraction clean = clean().build();
			Field original = fieldByName(clean, name);
			Check c = only(validate(clean().with(name,
					field(original.value(), confidence, original.sourceText(), false))), "LOW_CONFIDENCE");
			assertThat(c.severity()).isEqualTo(Severity.REVIEW);
			assertThat(c.fields()).containsExactly(name);
		}

		@Test
		void messageMatchesSpec() {
			Check c = only(validate(clean().withTotal(field("300.00", Confidence.MEDIUM, "£300.00", false))),
					"LOW_CONFIDENCE");
			assertThat(c.message()).isEqualTo("The AI wasn't sure about the total. Check it against the document.");
		}

		@Test
		void nullConfidenceCountsAsLow() {
			assertThat(codes(validate(clean().withTotal(field("300.00", null, "£300.00", false)))))
					.containsExactly("LOW_CONFIDENCE");
		}

		@Test
		void editedFieldIsNotFlagged() {
			assertThat(validate(clean().withTotal(field("300.00", Confidence.LOW, "£300.00", true)))).isEmpty();
		}

		@Test
		void missingValueIsNotFlaggedAsLowConfidence() {
			assertThat(codes(validate(clean().withDueDate(Field.missing())))).doesNotContain("LOW_CONFIDENCE");
		}

		@Test
		void unwatchedFieldIsNotFlagged() {
			assertThat(validate(clean().with("vendorAddress", field("Somewhere", Confidence.LOW, null, false))))
					.isEmpty();
		}

		@Test
		void lineItemBelowHigh() {
			LineItem medium = new LineItem("Toner", "1", "45.00", "20", "45.00", Confidence.MEDIUM, false);
			Check c = only(validate(clean().withLineItems(List.of(
					line("Paper", "10", "18.50", "185.00"), medium, line("Pens", "4", "5.00", "20.00")))),
					"LOW_CONFIDENCE");
			assertThat(c.message()).isEqualTo("The AI wasn't sure about line 2. Check it against the document.");
			assertThat(c.fields()).containsExactly("lineItems[1].lineTotal");
		}

		@Test
		void editedLineItemIsNotFlagged() {
			LineItem edited = new LineItem("Toner", "1", "45.00", "20", "45.00", Confidence.LOW, true);
			assertThat(validate(clean().withLineItems(List.of(
					line("Paper", "10", "18.50", "185.00"), edited, line("Pens", "4", "5.00", "20.00"))))).isEmpty();
		}
	}

	@Nested
	class Rule19to21 {

		@Test
		void noLineItems() {
			Check c = only(validate(clean().withLineItems(List.of())), "NO_LINE_ITEMS");
			assertThat(c.severity()).isEqualTo(Severity.REVIEW);
		}

		@Test
		void nonGbp() {
			Check c = only(validate(clean().withCurrency(high("EUR"))), "NON_GBP");
			assertThat(c.severity()).isEqualTo(Severity.REVIEW);
			assertThat(c.message()).isEqualTo("Currency is EUR, not GBP.");
			assertThat(c.fields()).containsExactly("currency");
		}

		@Test
		void highValue() {
			Check c = only(validate(clean()
					.withLineItems(List.of(line("Roof repairs", "1", "10333.33", "10333.33")))
					.withAmounts("10333.33", "2066.67", "12400.00")), "HIGH_VALUE");
			assertThat(c.severity()).isEqualTo(Severity.REVIEW);
			assertThat(c.message()).isEqualTo("Total £12,400.00 is over £10,000.00. A second approver is needed.");
		}

		@Test
		void exactlyTheThresholdIsNotHighValue() {
			assertThat(codes(validate(clean().withTotal("10000.00")))).doesNotContain("HIGH_VALUE");
		}
	}

	@Nested
	class Rule22to24InfoAndAiNotes {

		@Test
		void currencyAssumed() {
			Check c = only(validate(clean().withCurrency(Field.missing())), "CURRENCY_ASSUMED");
			assertThat(c.severity()).isEqualTo(Severity.INFO);
			assertThat(c.message()).isEqualTo("No currency shown. Assumed GBP.");
		}

		@Test
		void optionalMissingOnePerField() {
			List<Check> checks = validate(clean().withDueDate(Field.missing()).withSubtotal(Field.missing())
					.withVatAmount(Field.missing()).withTotal("250.00"));
			List<Check> optional = checks.stream().filter(c -> c.code().equals("OPTIONAL_MISSING")).toList();
			assertThat(optional).extracting(Check::message)
					.containsExactly("No due date found.", "No subtotal found.", "No VAT amount found.");
			assertThat(optional).allMatch(c -> c.severity() == Severity.INFO);
		}

		@Test
		void aiNotesNeedReview() {
			// Deviation from the spec (INFO): the AI's own notes are REVIEW, because its confidence was
			// HIGH on handwriting in verification sample 07 and only its note flagged it.
			List<Check> checks = validate(clean().withAiNotes(List.of("amounts handwritten", "page 2 cut off")));
			assertThat(checks).extracting(Check::code).containsExactly("AI_NOTE", "AI_NOTE");
			assertThat(checks).extracting(Check::message).containsExactly("amounts handwritten", "page 2 cut off");
			assertThat(checks).allMatch(c -> c.severity() == Severity.REVIEW);
		}

		@Test
		void blankAiNotesAreIgnored() {
			assertThat(validate(clean().withAiNotes(List.of("  ", "")))).isEmpty();
		}
	}

	private static Field fieldByName(Extraction e, String name) {
		return switch (name) {
			case "vendorName" -> e.vendorName();
			case "invoiceNumber" -> e.invoiceNumber();
			case "invoiceDate" -> e.invoiceDate();
			case "dueDate" -> e.dueDate();
			case "subtotal" -> e.subtotal();
			case "vatAmount" -> e.vatAmount();
			case "total" -> e.total();
			default -> throw new IllegalArgumentException(name);
		};
	}
}
