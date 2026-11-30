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
			"£1,234.50     | 1234.50",
			"(12.00)       | -12.00",
			"12            | 12.00",
			"-12.00        | -12.00",
			"GBP 1,234.50  | 1234.50",
			"' 12.5 '      | 12.50",
			"£ 300.00      | 300.00",
			"0.005         | 0.01",
			"12 EUR        | 12.00",
			"₹1,23,456.00  | 123456.00",
			"$1,200        | 1200.00",
			"¥12,000       | 12000.00",
			"1.234,56      | 1234.56",
			"€ 99,90       | 99.90",
			"1.234.567     | 1234567.00",
			"1,234         | 1234.00",
			"1.234         | 1.23",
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
	@ValueSource(strings = { "1,2O0", "", "abc", "12.", "£", "1.2.3", "()" })
	void rejectsUnreadable(String input) {
		assertThat(Money.parse(input)).isEmpty();
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"1234.5      | £1,234.50",
			"-12         | -£12.00",
			"0           | £0.00",
			"1234567.891 | £1,234,567.891",
			"5           | £5.00",
	})
	void formatsPoundsByDefault(String input, String expected) {
		assertThat(Money.fmt(new BigDecimal(input))).isEqualTo(expected);
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"INR | 123456      | ₹1,23,456.00",
			"INR | 12345678.9  | ₹1,23,45,678.90",
			"INR | 999         | ₹999.00",
			"JPY | 1200        | ¥1,200",
			"JPY | 1200.50     | ¥1,200.50",
			"USD | -5          | -$5.00",
			"EUR | 1234.5      | €1,234.50",
			"CHF | 10          | CHF 10.00",
			"AUD | 275         | A$275.00",
			"USD | 0.045       | $0.045",
	})
	void formatsByCurrency(String currency, String input, String expected) {
		assertThat(Money.fmt(new BigDecimal(input), currency)).isEqualTo(expected);
	}

	@Test
	void parseExactKeepsUnitPriceDecimals() {
		assertThat(Money.parseExact("$0.045")).contains(new BigDecimal("0.045"));
		assertThat(Money.parseExact("1.234,5678")).contains(new BigDecimal("1234.5678"));
		assertThat(Money.parse("$0.045")).contains(new BigDecimal("0.05"));
		assertThat(Money.parseExact("abc")).isEmpty();
	}

	@Test
	void noCurrencyGivesJustTheNumber() {
		assertThat(Money.fmt(new BigDecimal("1234.5"), null)).isEqualTo("1,234.50");
	}
}
