package com.invoicechecker.check;

import static com.invoicechecker.TestExtractions.clean;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.invoicechecker.check.TaxRules.TaxIdResult;
import com.invoicechecker.model.Field;

class TaxRulesTest {

	@Test
	void gstinExamplesFromPythonStdnum() {
		// The documented examples of python-stdnum's stdnum.in_.gstin
		assertThat(TaxRules.checkTaxId("IN", "27AAPFU0939F1ZV")).isEqualTo(TaxIdResult.VALID);
		assertThat(TaxRules.checkTaxId("IN", "27AAPFU0939F1ZO")).isEqualTo(TaxIdResult.BAD_CHECK_DIGIT);
		assertThat(TaxRules.checkTaxId("IN", "27AAPFU0939F1Z")).isEqualTo(TaxIdResult.BAD_FORMAT);
		assertThat(TaxRules.checkTaxId("IN", "369296450896540")).isEqualTo(TaxIdResult.BAD_FORMAT);
		assertThat(TaxRules.checkTaxId("IN", "27 AAPFU 0939 F1ZV")).isEqualTo(TaxIdResult.VALID);
	}

	@Test
	void abnExamplesFromPythonStdnum() {
		assertThat(TaxRules.checkTaxId("AU", "83 914 571 673")).isEqualTo(TaxIdResult.VALID);
		assertThat(TaxRules.checkTaxId("AU", "51824753556")).isEqualTo(TaxIdResult.VALID);
		assertThat(TaxRules.checkTaxId("AU", "ABN 51 824 753 556")).isEqualTo(TaxIdResult.VALID);
		assertThat(TaxRules.checkTaxId("AU", "99 999 999 999")).isEqualTo(TaxIdResult.BAD_CHECK_DIGIT);
		assertThat(TaxRules.checkTaxId("AU", "1234")).isEqualTo(TaxIdResult.BAD_FORMAT);
	}

	@ParameterizedTest
	@CsvSource({
			"GB, GB 123 4567 89, VALID", "GB, 123456789012, VALID", "GB, GB12 345, BAD_FORMAT",
			"DE, DE123456789, VALID", "DE, 12345678, BAD_FORMAT", "NL, NL123456789B01, VALID",
			"US, 12-3456789, UNKNOWN_COUNTRY", "BR, 12.345.678/0001-90, UNKNOWN_COUNTRY",
	})
	void otherCountries(String country, String id, TaxIdResult expected) {
		assertThat(TaxRules.checkTaxId(country, id)).isEqualTo(expected);
	}

	@Test
	void indiaRatesDependOnTheInvoiceDate() {
		assertThat(TaxRules.standardRates("IN", LocalDate.of(2025, 9, 21)).orElseThrow())
				.contains(new BigDecimal("12"), new BigDecimal("28")).doesNotContain(new BigDecimal("40"));
		assertThat(TaxRules.standardRates("IN", LocalDate.of(2025, 9, 22)).orElseThrow())
				.contains(new BigDecimal("5"), new BigDecimal("18"), new BigDecimal("40"))
				.doesNotContain(new BigDecimal("12"), new BigDecimal("28"));
	}

	@Test
	void singaporeRateByYear() {
		assertThat(TaxRules.standardRates("SG", LocalDate.of(2023, 6, 1)).orElseThrow()).contains(new BigDecimal("8"));
		assertThat(TaxRules.standardRates("SG", LocalDate.of(2026, 6, 1)).orElseThrow()).contains(new BigDecimal("9"));
	}

	@Test
	void countriesWithoutATableHaveNoRates() {
		assertThat(TaxRules.standardRates("US", LocalDate.of(2026, 1, 1))).isEmpty();
		assertThat(TaxRules.standardRates(null, LocalDate.of(2026, 1, 1))).isEmpty();
	}

	@Test
	void countryComesFromTheAiThenTheTaxNumberThenTheCurrency() {
		assertThat(TaxRules.country(clean().withSupplierCountry("de").build())).contains("DE");
		assertThat(TaxRules.country(clean().withVendorVatNumber("27AAPFU0939F1ZV").withCurrency("USD").build()))
				.contains("IN");
		assertThat(TaxRules.country(clean().withVendorVatNumber("DE123456789").build())).contains("DE");
		assertThat(TaxRules.country(clean().withVendorVatNumber(Field.missing()).withCurrency("INR").build()))
				.contains("IN");
		assertThat(TaxRules.country(clean().withVendorVatNumber(Field.missing()).withCurrency("EUR").build())).isEmpty();
	}

	@Test
	void namesAndDateOrder() {
		assertThat(TaxRules.countryName("IN")).isEqualTo("India");
		assertThat(TaxRules.inCountry("GB")).isEqualTo("the United Kingdom");
		assertThat(TaxRules.taxName("IN")).isEqualTo("GST");
		assertThat(TaxRules.taxName("DE")).isEqualTo("VAT");
		assertThat(TaxRules.monthFirst("US")).isTrue();
		assertThat(List.of("GB", "IN", "DE")).noneMatch(TaxRules::monthFirst);
	}
}
