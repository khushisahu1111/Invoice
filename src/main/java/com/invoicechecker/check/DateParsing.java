package com.invoicechecker.check;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class DateParsing {

	private static final Pattern NUMERIC_DATE = Pattern.compile("(\\d{1,2})[/.\\-](\\d{1,2})[/.\\-](\\d{2,4})");
	private static final DateTimeFormatter DISPLAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.UK);

	private DateParsing() {
	}

	/** Strict ISO yyyy-MM-dd. */
	public static Optional<LocalDate> parseIso(String text) {
		if (text == null) {
			return Optional.empty();
		}
		try {
			return Optional.of(LocalDate.parse(text.trim()));
		}
		catch (DateTimeParseException e) {
			return Optional.empty();
		}
	}

	/** True if the text holds a numeric date whose first two numbers are both ≤ 12 and differ (e.g. 03/04/2026). */
	public static boolean isAmbiguous(String sourceText) {
		if (sourceText == null) {
			return false;
		}
		Matcher m = NUMERIC_DATE.matcher(sourceText);
		if (!m.find()) {
			return false;
		}
		int a = Integer.parseInt(m.group(1));
		int b = Integer.parseInt(m.group(2));
		return a <= 12 && b <= 12 && a != b;
	}

	/** 2026-03-04 → "4 March 2026". */
	public static String fmt(LocalDate date) {
		return date.format(DISPLAY);
	}
}
