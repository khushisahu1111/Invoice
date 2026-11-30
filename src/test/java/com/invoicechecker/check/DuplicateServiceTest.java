package com.invoicechecker.check;

import static com.invoicechecker.TestExtractions.clean;
import static com.invoicechecker.TestExtractions.high;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.invoicechecker.TestExtractions;
import com.invoicechecker.check.DuplicateService.DuplicateResult;
import com.invoicechecker.config.AppProperties;
import com.invoicechecker.model.Check;
import com.invoicechecker.model.ConfirmedInvoice;
import com.invoicechecker.model.Decision;
import com.invoicechecker.model.DuplicateMatch;
import com.invoicechecker.model.Field;
import com.invoicechecker.model.MatchType;
import com.invoicechecker.model.Severity;
import com.invoicechecker.model.Status;
import com.invoicechecker.store.InMemoryInvoiceStore;

class DuplicateServiceTest {

	private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-29T12:00:00Z"), ZoneId.of("Europe/London"));

	private InMemoryInvoiceStore store;
	private DuplicateService service;

	@BeforeEach
	void setUp() {
		store = new InMemoryInvoiceStore();
		service = new DuplicateService(store,
				new AppProperties(new AppProperties.Gemini("", "m", "http://localhost", 5),
						java.util.Map.of(), null, 365, new BigDecimal("0.02")),
				CLOCK);
		// Already confirmed on 12 Nov 2026: ACME Ltd INV-0042, dated 16 Nov 2026, £120.00
		store.save(confirmed("ACME Ltd", "INV-0042", "2026-11-16", "120.00"));
	}

	/** An approved record saved before decisions existed (decision null), like the records already in Atlas. */
	private static ConfirmedInvoice confirmed(String vendor, String number, String date, String total) {
		return new ConfirmedInvoice(null, vendor, Normalizer.vendorKey(vendor), number,
				Normalizer.invoiceNumberKey(number), date, total, "GBP", Status.READY, List.of(), false, null,
				"x.pdf", Instant.parse("2026-11-12T10:00:00Z"), null, null);
	}

	private static ConfirmedInvoice disapproved(String vendor, String number, String date, String total) {
		return new ConfirmedInvoice(null, vendor, Normalizer.vendorKey(vendor), number,
				Normalizer.invoiceNumberKey(number), date, total, "GBP", Status.READY, List.of(), false, null,
				"x.pdf", Instant.parse("2026-11-20T10:00:00Z"), Decision.DISAPPROVED, "Work not carried out");
	}

	@Test
	void previouslyDisapprovedInvoiceWarnsButDoesNotBlock() {
		store.save(disapproved("Kestrel Grounds Maintenance", "KGM-1187", "2026-11-10", "864.00"));

		DuplicateResult r = check("Kestrel Grounds Maintenance", "KGM-1187", "2026-11-10", "864.00");

		assertThat(r.checks()).hasSize(1);
		Check c = r.checks().get(0);
		assertThat(c.code()).isEqualTo("PREVIOUSLY_DISAPPROVED");
		assertThat(c.severity()).isEqualTo(Severity.REVIEW);
		assertThat(c.fields()).containsExactly("invoiceNumber");
		assertThat(c.message()).isEqualTo("Disapproved before, on 20 Nov 2026: Kestrel Grounds Maintenance invoice "
				+ "KGM-1187 for £864.00. Reason given: Work not carried out");
		assertThat(r.matches()).as("disapproved records are not listed as duplicates").isEmpty();
	}

	@Test
	void disapprovedRecordWithOnlySameSupplierAndAmountIsIgnored() {
		store.save(disapproved("Kestrel Grounds Maintenance", "KGM-1100", "2026-08-01", "864.00"));

		assertThat(check("Kestrel Grounds Maintenance", "KGM-1187", "2026-11-10", "864.00").checks()).isEmpty();
	}

	@Test
	void sameAmountInADifferentCurrencyIsNotTheSameTotal() {
		// ACME Ltd, £120.00 on 16 Nov is confirmed; a €120.00 invoice from them on the same day is not a duplicate.
		DuplicateResult r = service.check(clean().withVendorName(high("ACME Ltd")).withInvoiceNumber(high("INV-0099"))
				.withInvoiceDate("2026-11-16").withTotal("120.00").withCurrency("EUR").build());
		assertThat(r.checks()).isEmpty();
	}

	@Test
	void recordWithoutDecisionCountsAsApproved() {
		// The record from setUp has decision == null and must still block as an exact duplicate.
		assertThat(check("ACME Ltd", "INV-0042", "2026-11-16", "120.00").checks())
				.extracting(Check::code).containsExactly("DUPLICATE_EXACT");
	}

	private DuplicateResult check(String vendor, String number, String date, String total) {
		TestExtractions b = clean()
				.withVendorName(vendor == null ? Field.missing() : high(vendor))
				.withInvoiceNumber(number == null ? Field.missing() : high(number))
				.withInvoiceDate(date == null ? Field.missing() : high(date))
				.withTotal(total == null ? Field.missing() : high(total));
		return service.check(b.build());
	}

	@Test
	void rule1ExactSameNumberAndVendor() {
		DuplicateResult r = check("ACME Ltd", "INV-0042", "2026-11-20", "999.00");

		assertThat(r.checks()).hasSize(1);
		Check c = r.checks().get(0);
		assertThat(c.code()).isEqualTo("DUPLICATE_EXACT");
		assertThat(c.severity()).isEqualTo(Severity.BLOCK);
		assertThat(c.fields()).containsExactly("invoiceNumber");
		assertThat(c.message()).isEqualTo("Already approved on 12 Nov 2026: ACME Ltd invoice INV-0042 for £120.00.");
		DuplicateMatch m = r.matches().get(0);
		assertThat(m.matchType()).isEqualTo(MatchType.EXACT);
		assertThat(m.id()).isEqualTo("id-1");
		assertThat(m.invoiceNumber()).isEqualTo("INV-0042");
		assertThat(m.confirmedAt()).isEqualTo(Instant.parse("2026-11-12T10:00:00Z"));
	}

	@Test
	void renumberedInvoiceIsExact() {
		assertThat(check("ACME Ltd", "42", "2026-11-16", "120.00").matches())
				.extracting(DuplicateMatch::matchType).containsExactly(MatchType.EXACT);
	}

	@Test
	void vendorSpelledDifferentlyIsExact() {
		assertThat(check("Acme Limited", "INV-0042", "2026-11-16", "120.00").matches())
				.extracting(DuplicateMatch::matchType).containsExactly(MatchType.EXACT);
	}

	@Test
	void firstMatchingRuleWinsSoOnlyOneCheckPerCandidate() {
		DuplicateResult r = check("ACME Ltd", "INV-0042", "2026-11-16", "120.00");
		assertThat(r.checks()).extracting(Check::code).containsExactly("DUPLICATE_EXACT");
	}

	@Test
	void rule2LikelySameNumberDifferentVendorSameTotal() {
		DuplicateResult r = check("Brightwater Plumbing", "0042", "2026-11-01", "120");

		assertThat(r.checks()).hasSize(1);
		Check c = r.checks().get(0);
		assertThat(c.code()).isEqualTo("DUPLICATE_LIKELY");
		assertThat(c.severity()).isEqualTo(Severity.BLOCK);
		assertThat(c.fields()).containsExactly("invoiceNumber");
		assertThat(r.matches().get(0).matchType()).isEqualTo(MatchType.LIKELY);
	}

	@Test
	void sameNumberDifferentVendorDifferentTotalIsNoMatch() {
		assertThat(check("Brightwater Plumbing", "INV-0042", "2026-11-16", "121.00").checks()).isEmpty();
	}

	@Test
	void rule3LikelySameVendorTotalAndDate() {
		DuplicateResult r = check("ACME Ltd", "INV-0099", "2026-11-16", "120.00");

		Check c = r.checks().get(0);
		assertThat(c.code()).isEqualTo("DUPLICATE_LIKELY");
		assertThat(c.severity()).isEqualTo(Severity.BLOCK);
		assertThat(c.fields()).containsExactly("total", "invoiceDate");
		assertThat(r.matches().get(0).matchType()).isEqualTo(MatchType.LIKELY);
	}

	@Test
	void rule4PossibleSameVendorAndTotalWithinWindow() {
		DuplicateResult r = check("ACME Ltd", "INV-0099", "2026-08-01", "120.00");

		Check c = r.checks().get(0);
		assertThat(c.code()).isEqualTo("POSSIBLE_DUPLICATE");
		assertThat(c.severity()).isEqualTo(Severity.REVIEW);
		assertThat(c.fields()).containsExactly("total", "invoiceDate");
		assertThat(c.message()).isEqualTo(
				"Similar invoice approved on 12 Nov 2026: ACME Ltd invoice INV-0042 for £120.00 (same supplier and amount).");
		assertThat(r.matches().get(0).matchType()).isEqualTo(MatchType.POSSIBLE);
	}

	@Test
	void windowEdgeExactly365DaysIsPossible() {
		// 2025-11-16 → 2026-11-16 is 365 days
		assertThat(check("ACME Ltd", "INV-0099", "2025-11-16", "120.00").checks())
				.extracting(Check::code).containsExactly("POSSIBLE_DUPLICATE");
	}

	@Test
	void outsideTheWindowIsNoMatch() {
		// 2025-11-15 → 2026-11-16 is 366 days
		assertThat(check("ACME Ltd", "INV-0099", "2025-11-15", "120.00").checks()).isEmpty();
	}

	@Test
	void sameVendorDifferentTotalIsNoMatch() {
		assertThat(check("ACME Ltd", "INV-0099", "2026-11-16", "130.00").checks()).isEmpty();
	}

	@Test
	void differentVendorAndDifferentTotalIsNoMatch() {
		assertThat(check("Kestrel Grounds Maintenance", "KGM-7", "2026-11-16", "300.00").checks()).isEmpty();
	}

	@Test
	void candidateFoundByBothLookupsIsReportedOnce() {
		// Found by vendor key AND by number key: still one match.
		assertThat(check("ACME Ltd", "INV-0042", "2026-11-16", "120.00").matches()).hasSize(1);
	}

	@Test
	void oneCheckPerMatchingCandidate() {
		store.save(confirmed("ACME Limited", "INV-0050", "2026-10-01", "120.00"));

		DuplicateResult r = check("ACME Ltd", "INV-0042", "2026-11-16", "120.00");

		assertThat(r.checks()).extracting(Check::code).containsExactly("DUPLICATE_EXACT", "POSSIBLE_DUPLICATE");
		assertThat(r.matches()).hasSize(2);
	}

	@Test
	void missingVendorAndNumberMeansNoLookupsAndNoMatch() {
		assertThat(check(null, null, "2026-11-16", "120.00").checks()).isEmpty();
	}

	@Test
	void emptyStoreIsNoMatch() {
		store = new InMemoryInvoiceStore();
		service = new DuplicateService(store,
				new AppProperties(null, java.util.Map.of(), null, 365, new BigDecimal("0.02")), CLOCK);
		assertThat(check("ACME Ltd", "INV-0042", "2026-11-16", "120.00").matches()).isEmpty();
	}
}
