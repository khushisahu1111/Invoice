package com.invoicechecker.check;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class NormalizerTest {

	@ParameterizedTest(name = "{0} -> {1}")
	@CsvSource(delimiter = '|', value = {
			"INV-0042       | 42",
			"inv 42         | 42",
			"0042           | 42",
			"Invoice No. 42 | 42",
			"INV/2026/0042  | 20260042",
			"A-0042         | A0042",
			"000            | 0",
			"INV            | INV",
	})
	void invoiceNumberKey(String input, String expected) {
		assertThat(Normalizer.invoiceNumberKey(input)).isEqualTo(expected);
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "", "   " })
	void invoiceNumberKeyBlankIsNull(String input) {
		assertThat(Normalizer.invoiceNumberKey(input)).isNull();
	}

	@ParameterizedTest(name = "{0} -> {1}")
	@CsvSource(delimiter = '|', value = {
			"ACME Ltd.                   | acme",
			"Acme Limited                | acme",
			"The Acme Company            | acme",
			"Smith & Sons Plumbing       | smith sons plumbing",
			"Smith and Sons Plumbing Ltd | smith sons plumbing",
	})
	void vendorKey(String input, String expected) {
		assertThat(Normalizer.vendorKey(input)).isEqualTo(expected);
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "", "   ", "The Company Ltd", "&" })
	void vendorKeyBlankOrOnlyStopWordsIsNull(String input) {
		assertThat(Normalizer.vendorKey(input)).isNull();
	}
}
