package com.invoicechecker.check;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class DateParsingTest {

	@Test
	void parsesIso() {
		assertThat(DateParsing.parseIso("2026-03-14")).contains(LocalDate.of(2026, 3, 14));
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "14/03/2026", "2026-02-30", "2026-3-14", "14 March 2026", "", "yesterday" })
	void rejectsNonIso(String input) {
		assertThat(DateParsing.parseIso(input)).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = { "03/04/2026", "3.4.26", "Date: 03-04-2026", "12/11/2026" })
	void ambiguousWhenBothNumbersAreTwelveOrLessAndDiffer(String text) {
		assertThat(DateParsing.isAmbiguous(text)).isTrue();
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "13/04/2026", "04/04/2026", "14 March 2026", "2026-04-03", "31/12/2026" })
	void notAmbiguous(String text) {
		assertThat(DateParsing.isAmbiguous(text)).isFalse();
	}

	@Test
	void formatsForMessages() {
		assertThat(DateParsing.fmt(LocalDate.of(2026, 3, 4))).isEqualTo("4 March 2026");
	}
}
