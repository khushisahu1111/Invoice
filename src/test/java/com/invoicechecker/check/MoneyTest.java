package com.invoicechecker.check;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class MoneyTest {

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"£1,234.50    | 1234.50",
			"(12.00)      | -12.00",
			"12           | 12.00",
			"-12.00       | -12.00",
			"GBP 1,234.50 | 1234.50",
			"' 12.5 '     | 12.50",
			"£ 300.00     | 300.00",
			"0.005        | 0.01",
	})
	void parsesAmounts(String input, String expected) {
		assertThat(Money.parse(input)).contains(new BigDecimal(expected));
	}

	@Test
	void resultAlwaysHasScaleTwo() {
		assertThat(Money.parse("12").orElseThrow().scale()).isEqualTo(2);
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "1,2O0", "", "abc", "12.", "£", "1.2.3", "()", "12 EUR" })
	void rejectsUnreadable(String input) {
		assertThat(Money.parse(input)).isEmpty();
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"1234.5      | £1,234.50",
			"-12         | -£12.00",
			"0           | £0.00",
			"1234567.891 | £1,234,567.89",
			"5           | £5.00",
	})
	void formats(String input, String expected) {
		assertThat(Money.fmt(new BigDecimal(input))).isEqualTo(expected);
	}
}
