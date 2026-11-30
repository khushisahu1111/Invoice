package com.invoicechecker.check;

import static com.invoicechecker.TestExtractions.clean;
import static com.invoicechecker.TestExtractions.field;
import static com.invoicechecker.TestExtractions.high;
import static com.invoicechecker.TestExtractions.line;
import static com.invoicechecker.TestExtractions.tax;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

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
	private static final Map<String, BigDecimal> THRESHOLDS = Map.of(
			"GBP", new BigDecimal("10000.00"), "INR", new BigDecimal("1100000.00"));

	private final ValidationService service = service(null);

	private static ValidationService service(String homeCurrency) {
		return new ValidationService(new AppProperties(new AppProperties.Gemini("", "test-model", "http://localhost", 5),
				THRESHOLDS, homeCurrency, 365, new BigDecimal("0.02")), CLOCK);
	}

	private List<Check> validate(TestExtractions b) {
		return service.validate(b.build());
	}

	private static List<String> codes(List<Check> checks) {
		return checks.stream().map(Check::code).toList();
	}

	private static List<Check> blockOrReview(List<Check> checks) {
		return checks.stream().filter(c -> c.severity() != Severity.INFO).toList();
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
				"NOT_AN_INVOICE", "MISSING_REQUIRED", "TOTAL_MISMATCH", "CURRENCY_MISSING", "AI_NOTE");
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
		void twoDifferentInvoiceNumbersBlock() {
			Check c = only(validate(clean().withMultipleInvoices(true)
					.withInvoiceNumbersFound(List.of("INV-0042", "INV-0043"))), "MULTIPLE_INVOICES");
			assertThat(c.severity()).isEqualTo(Severity.BLOCK);
			assertThat(c.message()).isEqualTo(
					"This file contains more than one invoice (INV-0042, INV-0043). Upload them separately.");
		}

		@Test
		void multiPageInvoiceWithOneNumberIsNotBlocked() {
			// The bug reported in testing: a 2-page invoice repeating its header was blocked as two invoices.
			List<Check> checks = validate(clean().withMultipleInvoices(true)
					.withInvoiceNumbersFound(List.of("INV-0042", "Invoice No. 42")));

			assertThat(codes(checks)).doesNotContain("MULTIPLE_INVOICES");
			assertThat(only(checks, "MULTIPLE_INVOICES_DOUBTFUL").severity()).isEqualTo(Severity.INFO);
			assertThat(blockOrReview(checks)).isEmpty();
		}

		@Test
		void twoNumbersWithoutTheFlagNeedReview() {
			Check c = only(validate(clean().withInvoiceNumbersFound(List.of("INV-0042", "INV-0099"))),
					"MULTIPLE_INVOICE_NUMBERS");
			assertThat(c.severity()).isEqualTo(Severity.REVIEW);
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
		@ValueSource(strings = { "subtotal", "vatAmount", "discount", "otherCharges", "roundingAdjustment" })
		void otherAmounts(String name) {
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

		@Test
		void taxLineAmount() {
			Check c = only(validate(clean().withTaxLines(List.of(tax("VAT", "20", "250.00", "5O.00")))),
					"UNREADABLE_AMOUNT");
			assertThat(c.message()).isEqualTo("Tax line 'VAT' amount '5O.00' could not be read.");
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
		void noTaxShownAndTotalHigherThanSubtotalBlocks() {
			Check c = only(validate(clean().withVatAmount(Field.missing()).withTotal("999.00")), "TOTAL_MISMATCH");
			assertThat(c.message()).isEqualTo("Subtotal £250.00 = £250.00 (no VAT amount shown), but the total says "
					+ "£999.00 (difference £749.00).");
		}

		@Test
		void invoiceWithoutTaxWhereSubtotalEqualsTotalPasses() {
			assertThat(codes(validate(clean().withVatAmount(Field.missing()).withTotal("250.00"))))
					.doesNotContain("TOTAL_MISMATCH");
		}

		@Test
		void skippedWhenTheTaxAmountIsUnreadable() {
			assertThat(codes(validate(clean().withVatAmount("fifty").withTotal("999.00"))))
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
			LineItem noTotal = new LineItem("Delivery", "1", null, "20", null, Confidence.HIGH, false, null);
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
	class DiscountsChargesAndRounding {

		@Test
		void documentDiscountReconcilesWithANoteForTheClerk() {
			List<Check> checks = validate(clean().withDiscount("25.00").withAmounts("250.00", "45.00", "270.00"));

			assertThat(blockOrReview(checks)).isEmpty();
			assertThat(only(checks, "TOTALS_RECONCILED").message()).isEqualTo(
					"Totals check out: subtotal £250.00 − discount £25.00 + VAT £45.00 = total £270.00.");
		}

		@Test
		void subtotalPrintedAfterTheDiscountAlsoReconciles() {
			// Lines add up to 250, the printed subtotal is already net of the 25 discount.
			assertThat(blockOrReview(validate(clean().withDiscount("25.00").withAmounts("225.00", "45.00", "270.00"))))
					.isEmpty();
		}

		@Test
		void shippingChargeReconciles() {
			List<Check> checks = validate(clean().withOtherCharges("10.00").withAmounts("250.00", "52.00", "312.00"));

			assertThat(blockOrReview(checks)).isEmpty();
			assertThat(only(checks, "TOTALS_RECONCILED").message()).isEqualTo(
					"Totals check out: subtotal £250.00 + charges £10.00 + VAT £52.00 = total £312.00.");
		}

		@Test
		void aGapNothingPrintedExplainsStillBlocks() {
			Check c = only(validate(clean().withDiscount("10.00").withAmounts("250.00", "50.00", "280.00")),
					"TOTAL_MISMATCH");
			assertThat(c.message()).isEqualTo("Subtotal £250.00 − discount £10.00 + VAT £50.00 = £290.00, but the total "
					+ "says £280.00 (difference £10.00).");
			assertThat(c.fields()).containsExactly("subtotal", "vatAmount", "total", "discount");
		}

		@Test
		void lineDiscountsAsAmountOrPercent() {
			List<Check> checks = validate(clean()
					.withLineItems(List.of(
							line("Chairs", "4", "50.00", "20", "20.00", "180.00"),
							line("Desk", "1", "300.00", "20", "10%", "270.00")))
					.withAmounts("450.00", "90.00", "540.00"));

			assertThat(checks).isEmpty();
		}

		@Test
		void wrongLineAfterDiscountIsStillFlagged() {
			Check c = only(validate(clean()
					.withLineItems(List.of(line("Chairs", "4", "50.00", "20", "20.00", "190.00")))
					.withAmounts("190.00", "38.00", "228.00")), "LINE_MATH");
			assertThat(c.message()).isEqualTo(
					"Line 1: 4 × £50.00 − discount £20.00 = £180.00, but the line total says £190.00.");
		}

		@Test
		void taxInclusivePricesReconcile() {
			List<Check> checks = validate(australian().withPricesIncludeTax(true));

			assertThat(blockOrReview(checks)).isEmpty();
			assertThat(only(checks, "TOTALS_RECONCILED").message()).isEqualTo("Totals check out: subtotal A$275.00 "
					+ "= total A$275.00 (prices already include GST of A$25.00).");
		}

		@Test
		void taxInclusiveIsNotAssumedUnlessTheInvoiceSaysSo() {
			assertThat(codes(validate(australian()))).contains("TOTAL_MISMATCH");
		}

		private TestExtractions australian() {
			return clean().withSupplierCountry("AU").withCurrency("AUD").withVendorVatNumber("ABN 51 824 753 556")
					.withLineItems(List.of(line("Consulting", "2", "110.00", "10", null, "220.00"),
							line("Travel", "1", "55.00", "10", null, "55.00")))
					.withAmounts("275.00", "25.00", "275.00");
		}
	}

	@Nested
	class FindingsFromTheEdgeCaseRun {

		@Test
		void unitPriceWithThreeDecimalsIsNotRounded() {
			// Sample 16: 2,000 business cards × $0.045 = $90.00
			assertThat(codes(validate(clean().withSupplierCountry("US").withCurrency("USD")
					.withLineItems(List.of(line("Business cards", "2000", "0.045", null, null, "90.00")))
					.withAmounts("90.00", "7.99", "97.99")))).doesNotContain("LINE_MATH");
		}

		@Test
		void taxTotalAddedUpFromPrintedTaxLinesIsNotFlagged() {
			// Samples 17 and 25 print only the tax lines; the AI added them up and said MEDIUM.
			List<Check> checks = validate(clean().withVatAmount(field("50.00", Confidence.MEDIUM, null, false))
					.withTaxLines(List.of(tax("VAT", "20", "250.00", "50.00"))));
			assertThat(checks).isEmpty();
		}

		@Test
		void taxTotalThatDoesNotMatchTheLinesIsStillFlagged() {
			assertThat(codes(validate(clean().withVatAmount(field("50.00", Confidence.MEDIUM, null, false)))))
					.contains("LOW_CONFIDENCE");
		}

		@Test
		void dollarSignReadFromTheSuppliersCountryIsAnInfoNote() {
			// Sample 19: "$" on an Australian invoice with an ABN; the AI said AUD with MEDIUM confidence.
			List<Check> checks = validate(clean().withSupplierCountry("AU").withVendorVatNumber("86 271 903 981")
					.withCurrency(field("AUD", Confidence.MEDIUM, "$", false))
					.withLineItems(List.of(line("Lunch", "1", "250.00", "10", null, "250.00")))
					.withAmounts("250.00", "25.00", "275.00"));
			assertThat(blockOrReview(checks)).isEmpty();
			assertThat(only(checks, "CURRENCY_FROM_COUNTRY").message())
					.isEqualTo("The currency symbol on the invoice was read as AUD because the supplier is in Australia.");
		}

		@Test
		void symbolCanComeFromThePrintedTotal() {
			// Sample 19 (second run): the AI gave the invoice number as the currency's source text, but the total says "$".
			List<Check> checks = validate(clean().withSupplierCountry("AU").withVendorVatNumber("86 271 903 981")
					.withCurrency(field("AUD", Confidence.MEDIUM, "WG-3381", false))
					.withTotal(field("275.00", Confidence.HIGH, "$275.00", false))
					.withLineItems(List.of(line("Lunch", "1", "250.00", "10", null, "250.00")))
					.withSubtotal("250.00").withVatAmount("25.00"));
			assertThat(codes(checks)).contains("CURRENCY_FROM_COUNTRY").doesNotContain("LOW_CONFIDENCE");
		}

		@Test
		void discountFromAPercentColumnWithoutTheSign() {
			// Real Odoo sample (R4): "Disc.%" column, value read as "10.00"; 1 × 1.00 − 10% = 0.90.
			assertThat(codes(validate(clean().withLineItems(List.of(line("Olive oil", "1", "1.00", "20", "10.00", "0.90")))
					.withAmounts("0.90", "0.18", "1.08")))).doesNotContain("LINE_MATH");
		}

		@Test
		void aDiscountThatFitsNeitherWayIsStillFlagged() {
			assertThat(codes(validate(clean().withLineItems(List.of(line("Olive oil", "1", "1.00", "20", "10.00", "0.50")))
					.withAmounts("0.50", "0.10", "0.60")))).contains("LINE_MATH");
		}

		@Test
		void severalUnsureLinesBecomeOneCheck() {
			// Real AWS sample (R2): the AI was unsure about all 8 lines.
			List<LineItem> unsure = new java.util.ArrayList<>();
			for (int i = 0; i < 3; i++) {
				unsure.add(new LineItem("Service " + i, null, null, null, i == 0 ? "250.00" : "0.00", Confidence.MEDIUM, false, null));
			}
			Check c = only(validate(clean().withLineItems(unsure)), "LOW_CONFIDENCE");
			assertThat(c.message()).isEqualTo("The AI wasn't sure about lines 1, 2, 3. Check them against the document.");
			assertThat(c.fields()).containsExactly("lineItems[0].lineTotal", "lineItems[1].lineTotal", "lineItems[2].lineTotal");
		}

		@Test
		void symbolFoundInsideALongSourceText() {
			// Real Odoo sample (R4): the AI put a whole block of page text in the currency's source text.
			List<Check> checks = validate(clean().withSupplierCountry("US").withVendorVatNumber((String) null)
					.withCurrency(field("USD", Confidence.MEDIUM, "$\nSubtotal $ 112.00\nBank Account: US1234567890", false)));
			assertThat(codes(checks)).contains("CURRENCY_FROM_COUNTRY").doesNotContain("LOW_CONFIDENCE");
		}

		@Test
		void euroOnAnInvoiceIsNeverExplainedAway() {
			assertThat(codes(validate(clean().withSupplierCountry("GB")
					.withCurrency(field("GBP", Confidence.MEDIUM, "€", false))
					.withTotal(field("300.00", Confidence.HIGH, "€300.00", false))))).contains("LOW_CONFIDENCE");
		}

		@Test
		void dollarSignWithoutAnIndependentCountryStillNeedsReview() {
			assertThat(codes(validate(clean().withVendorVatNumber((String) null)
					.withCurrency(field("USD", Confidence.MEDIUM, "$", false))))).contains("LOW_CONFIDENCE");
		}
	}

	@Nested
	class TaxRatesAndAmounts {

		@Test
		void lineRatesMustProduceTheTaxAmount() {
			Check c = only(validate(clean().withAmounts("250.00", "43.75", "293.75")), "TAX_AMOUNT_MISMATCH");
			assertThat(c.severity()).isEqualTo(Severity.REVIEW);
			assertThat(c.message()).isEqualTo("The line items' rates (20%) give VAT of £50.00, but the VAT amount says "
					+ "£43.75 (difference £6.25).");
		}

		@Test
		void effectiveRateWhenNoRateIsPrinted() {
			Check c = only(validate(noRates().withAmounts("250.00", "43.75", "293.75")), "TAX_RATE_UNUSUAL");
			assertThat(c.severity()).isEqualTo(Severity.REVIEW);
			assertThat(c.message()).isEqualTo("VAT is 17.5% of the subtotal. Standard VAT rates in the United Kingdom "
					+ "are 0%, 5%, 20%. It may be a mixed-rate invoice.");
			assertThat(c.fields()).containsExactly("vatAmount");
		}

		@ParameterizedTest
		@CsvSource({ "12.50, 262.50", "51.00, 301.00", "48.75, 298.75", "0.00, 250.00" })
		void fivePercentTwentyPercentWithinHalfAPointAndZeroPass(String vat, String total) {
			// 5%, 20.4%, 19.5%, 0%
			assertThat(codes(validate(noRates().withAmounts("250.00", vat, total)))).doesNotContain("TAX_RATE_UNUSUAL");
		}

		@Test
		void justOutsideHalfAPointFails() {
			// 51.50 / 250 = 20.6%
			assertThat(codes(validate(noRates().withAmounts("250.00", "51.50", "301.50")))).contains("TAX_RATE_UNUSUAL");
		}

		@Test
		void printedNonStandardRate() {
			Check c = only(validate(clean()
					.withLineItems(List.of(line("Service", "1", "250.00", "17.5", null, "250.00")))
					.withAmounts("250.00", "43.75", "293.75")), "TAX_RATE_UNUSUAL");
			assertThat(c.message()).isEqualTo(
					"17.5% isn't a standard rate. Standard VAT rates in the United Kingdom are 0%, 5%, 20%.");
		}

		@Test
		void taxLineArithmeticAndSum() {
			List<Check> checks = validate(clean().withTaxLines(List.of(tax("VAT", "20", "250.00", "55.00"))));

			assertThat(only(checks, "TAX_LINE_MATH").message())
					.isEqualTo("VAT 20% of £250.00 is £50.00, but the invoice shows £55.00.");
			assertThat(only(checks, "TAX_LINES_MISMATCH").message())
					.isEqualTo("The tax lines add up to £55.00, but the VAT total says £50.00.");
		}

		private TestExtractions noRates() {
			return clean().withLineItems(List.of(line("Paper", "10", "18.50", null, null, "185.00"),
					line("Toner", "1", "45.00", null, null, "45.00"), line("Pens", "4", "5.00", null, null, "20.00")));
		}
	}

	@Nested
	class IndiaGst {

		/** Intra-state invoice from Maharashtra: CGST 9% + SGST 9%, after GST 2.0. */
		private TestExtractions indian() {
			return clean().withSupplierCountry("IN").withCurrency("INR").withVendorVatNumber("27AAPFU0939F1ZV")
					.withInvoiceDate("2026-11-10").withDueDate("2026-12-10")
					.withLineItems(List.of(line("Steel almirah", "2", "12500.00", "18", null, "25000.00"),
							line("Office chair", "4", "3200.00", "18", null, "12800.00")))
					.withAmounts("37800.00", "6804.00", "44604.00")
					.withTaxLines(List.of(tax("CGST", "9", "37800.00", "3402.00"), tax("SGST", "9", "37800.00", "3402.00")));
		}

		@Test
		void cleanGstInvoicePasses() {
			assertThat(validate(indian())).isEmpty();
		}

		@Test
		void roundOffReconcilesAndIndianGroupingIsUsed() {
			List<Check> checks = validate(indian()
					.withLineItems(List.of(line("Printer cartridge", "1", "1234.56", "18", null, "1234.56")))
					.withAmounts("1234.56", "222.22", "1457.00").withRounding("0.22")
					.withTaxLines(List.of(tax("CGST", "9", "1234.56", "111.11"), tax("SGST", "9", "1234.56", "111.11"))));

			assertThat(blockOrReview(checks)).isEmpty();
			assertThat(only(checks, "TOTALS_RECONCILED").message()).isEqualTo(
					"Totals check out: subtotal ₹1,234.56 + GST ₹222.22 + rounding ₹0.22 = total ₹1,457.00.");
		}

		@Test
		void cgstAndSgstMustBeEqual() {
			Check c = only(validate(indian().withAmounts("37800.00", "6902.00", "44702.00")
					.withTaxLines(List.of(tax("CGST", "9", "37800.00", "3402.00"), tax("SGST", "9", "37800.00", "3500.00")))),
					"GST_SPLIT_MISMATCH");
			assertThat(c.message()).isEqualTo("CGST (₹3,402.00) and SGST (₹3,500.00) should be two equal halves of the GST.");
		}

		@Test
		void igstWithCgstIsFlagged() {
			assertThat(codes(validate(indian().withTaxLines(
					List.of(tax("IGST", "9", "37800.00", "3402.00"), tax("CGST", "9", "37800.00", "3402.00"))))))
					.contains("GST_MIXED");
		}

		@Test
		void twelvePercentIsUnusualAfterGst2() {
			Check c = only(validate(indian()
					.withLineItems(List.of(line("Notebooks", "100", "100.00", "12", null, "10000.00")))
					.withAmounts("10000.00", "1200.00", "11200.00")
					.withTaxLines(List.of(tax("CGST", "6", "10000.00", "600.00"), tax("SGST", "6", "10000.00", "600.00")))),
					"TAX_RATE_UNUSUAL");
			assertThat(c.message()).isEqualTo("12% isn't a standard rate. Standard GST rates in India are "
					+ "0%, 0.1%, 0.25%, 1.5%, 3%, 5%, 18%, 40%.");
		}

		@Test
		void twelvePercentWasStandardBeforeGst2() {
			assertThat(codes(validate(indian().withInvoiceDate("2025-09-01").withDueDate("2025-10-01")
					.withLineItems(List.of(line("Notebooks", "100", "100.00", "12", null, "10000.00")))
					.withAmounts("10000.00", "1200.00", "11200.00")
					.withTaxLines(List.of(tax("CGST", "6", "10000.00", "600.00"), tax("SGST", "6", "10000.00", "600.00"))))))
					.doesNotContain("TAX_RATE_UNUSUAL");
		}

		@Test
		void gstinWithAWrongCheckDigit() {
			Check c = only(validate(indian().withVendorVatNumber("27AAPFU0939F1ZO")), "TAX_ID_CHECK_DIGIT");
			assertThat(c.message()).isEqualTo("GSTIN '27AAPFU0939F1ZO' fails its check-digit test, so it may be "
					+ "mistyped or invented. Check it on the official register.");
		}

		@Test
		void gstinInTheWrongFormat() {
			assertThat(codes(validate(indian().withVendorVatNumber("27AAPFU0939")))).contains("TAX_ID_FORMAT");
		}

		@Test
		void missingGstin() {
			Check c = only(validate(indian().withVendorVatNumber((String) null)), "MISSING_TAX_ID");
			assertThat(c.message()).isEqualTo("GST is charged but no supplier GSTIN is shown.");
		}

		@Test
		void highValueUsesTheRupeeThreshold() {
			Check c = only(validate(indian()
					.withLineItems(List.of(line("Server rack", "1", "1100000.00", "18", null, "1100000.00")))
					.withAmounts("1100000.00", "198000.00", "1298000.00")
					.withTaxLines(List.of(tax("CGST", "9", "1100000.00", "99000.00"),
							tax("SGST", "9", "1100000.00", "99000.00")))), "HIGH_VALUE");
			assertThat(c.message()).isEqualTo("Total ₹12,98,000.00 is over ₹11,00,000.00. A second approver is needed.");
		}
	}

	@Nested
	class OtherCountries {

		@Test
		void usSalesTaxRateIsNotCheckedButArithmeticIs() {
			List<Check> checks = validate(clean().withSupplierCountry("US").withCurrency("USD").withVendorVatNumber((String) null)
					.withLineItems(List.of(line("Widget", "10", "100.00", null, null, "1000.00")))
					.withAmounts("1000.00", "88.75", "1088.75"));

			assertThat(blockOrReview(checks)).isEmpty();
			assertThat(only(checks, "TAX_RATE_NOT_CHECKED").message()).isEqualTo("US sales tax rates vary by state and "
					+ "city, so the rate itself wasn't checked. The tax arithmetic was checked.");
		}

		@Test
		void unknownCountry() {
			List<Check> checks = validate(clean().withVendorVatNumber((String) null).withCurrency("BRL")
					.withLineItems(List.of(line("Service", "1", "250.00", null, null, "250.00"))));

			assertThat(only(checks, "TAX_RATE_NOT_CHECKED").message()).startsWith(
					"The supplier's country couldn't be identified");
			assertThat(only(checks, "MISSING_TAX_ID").message()).isEqualTo(
					"Tax is charged but no supplier tax number is shown.");
		}

		@Test
		void yenHasNoDecimalsInMessages() {
			Check c = only(validate(clean().withSupplierCountry("JP").withCurrency("JPY").withVendorVatNumber("T1234567890123")
					.withLineItems(List.of(line("Consulting", "1", "10000", "10", null, "10000")))
					.withAmounts("10000", "1000", "11500")), "TOTAL_MISMATCH");
			assertThat(c.message()).isEqualTo(
					"Subtotal ¥10,000 + consumption tax ¥1,000 = ¥11,000, but the total says ¥11,500 (difference ¥500).");
		}
	}

	@Nested
	class TaxNumber {

		@Test
		void missingVatNumberWhenVatCharged() {
			Check c = only(validate(clean().withVendorVatNumber(Field.missing())), "MISSING_TAX_ID");
			assertThat(c.severity()).isEqualTo(Severity.REVIEW);
			assertThat(c.message()).isEqualTo("VAT is charged but no supplier VAT number is shown.");
			assertThat(c.fields()).containsExactly("vendorVatNumber");
		}

		@Test
		void noVatChargedNoVatNumberIsFine() {
			assertThat(codes(validate(clean().withVendorVatNumber(Field.missing())
					.withAmounts("250.00", "0.00", "250.00")))).doesNotContain("MISSING_TAX_ID");
		}

		@Test
		void badFormat() {
			Check c = only(validate(clean().withVendorVatNumber(high("GB12 345"))), "TAX_ID_FORMAT");
			assertThat(c.severity()).isEqualTo(Severity.REVIEW);
			assertThat(c.message()).isEqualTo("VAT number 'GB12 345' doesn't look like a valid United Kingdom VAT number "
					+ "(GB followed by 9 or 12 digits).");
		}

		@ParameterizedTest
		@ValueSource(strings = { "GB 123 4567 89", "123456789", "gb123456789", "GB123456789012", "123 4567 89 012" })
		void goodFormats(String number) {
			assertThat(codes(validate(clean().withVendorVatNumber(high(number))))).doesNotContain("TAX_ID_FORMAT");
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
			assertThat(c.message()).isEqualTo("Date '03/04/2026' was read as 3 April 2026 (day/month order, as usual in "
					+ "the United Kingdom). Please check.");
			assertThat(c.fields()).containsExactly("invoiceDate");
		}

		@Test
		void americanDatesAreMonthFirst() {
			Check c = only(validate(clean().withSupplierCountry("US").withCurrency("USD")
					.withInvoiceDate(field("2026-03-04", Confidence.HIGH, "03/04/2026", false))
					.withDueDate("2026-04-04")), "DATE_AMBIGUOUS");
			assertThat(c.message()).isEqualTo("Date '03/04/2026' was read as 4 March 2026 (month/day order, as usual in "
					+ "the United States). Please check.");
		}

		@Test
		void unknownCountrySaysSo() {
			Check c = only(validate(clean().withVendorVatNumber((String) null).withCurrency((String) null)
					.withInvoiceDate(field("2026-04-03", Confidence.HIGH, "03/04/2026", false))), "DATE_AMBIGUOUS");
			assertThat(c.message()).contains("(day/month order; the supplier's country isn't known)");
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
				"vendorName, MEDIUM", "invoiceNumber, LOW", "invoiceDate, MEDIUM", "dueDate, LOW", "currency, MEDIUM",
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
			LineItem medium = new LineItem("Toner", "1", "45.00", "20", "45.00", Confidence.MEDIUM, false, null);
			Check c = only(validate(clean().withLineItems(List.of(
					line("Paper", "10", "18.50", "185.00"), medium, line("Pens", "4", "5.00", "20.00")))),
					"LOW_CONFIDENCE");
			assertThat(c.message()).isEqualTo("The AI wasn't sure about line 2. Check it against the document.");
			assertThat(c.fields()).containsExactly("lineItems[1].lineTotal");
		}

		@Test
		void editedLineItemIsNotFlagged() {
			LineItem edited = new LineItem("Toner", "1", "45.00", "20", "45.00", Confidence.LOW, true, null);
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
		void foreignCurrencyOnlyWhenAHomeCurrencyIsSet() {
			TestExtractions euro = clean().withCurrency("EUR");
			assertThat(codes(service.validate(euro.build()))).doesNotContain("FOREIGN_CURRENCY");

			Check c = only(service("GBP").validate(euro.build()), "FOREIGN_CURRENCY");
			assertThat(c.severity()).isEqualTo(Severity.REVIEW);
			assertThat(c.message()).isEqualTo(
					"The invoice is in EUR, but you pay in GBP. Check how the exchange rate will be handled.");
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

		@Test
		void currencyWithoutAThresholdHasNoHighValueCheck() {
			assertThat(codes(validate(clean().withCurrency("CHF").withTotal("99999.00")))).doesNotContain("HIGH_VALUE");
		}
	}

	@Nested
	class Rule22to24CurrencyInfoAndAiNotes {

		@Test
		void currencyMissingNeedsReview() {
			Check c = only(validate(clean().withCurrency(Field.missing())), "CURRENCY_MISSING");
			assertThat(c.severity()).isEqualTo(Severity.REVIEW);
			assertThat(c.message()).isEqualTo(
					"No currency is shown on the invoice. Check which currency it is in before deciding.");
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
			case "currency" -> e.currency();
			case "subtotal" -> e.subtotal();
			case "vatAmount" -> e.vatAmount();
			case "total" -> e.total();
			default -> throw new IllegalArgumentException(name);
		};
	}
}
