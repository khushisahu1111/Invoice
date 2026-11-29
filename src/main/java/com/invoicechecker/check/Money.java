package com.invoicechecker.check;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** Lenient money parsing and £ formatting. Money is BigDecimal with scale 2. */
public final class Money {

	private static final Pattern NUMBER = Pattern.compile("^-?\\d+(\\.\\d+)?$");

	private Money() {
	}

	/**
	 * Strips £, GBP, commas and spaces; "(12.00)" becomes -12.00. Returns the amount with scale 2,
	 * or empty if it isn't a plain number after that.
	 */
	public static Optional<BigDecimal> parse(String text) {
		if (text == null) {
			return Optional.empty();
		}
		String s = text.replace("£", "").replace("GBP", "").replace(",", "").replaceAll("\\s+", "");
		if (s.startsWith("(") && s.endsWith(")") && s.length() > 2) {
			s = "-" + s.substring(1, s.length() - 1);
		}
		if (!NUMBER.matcher(s).matches()) {
			return Optional.empty();
		}
		return Optional.of(new BigDecimal(s).setScale(2, RoundingMode.HALF_UP));
	}

	/** 1234.5 → "£1,234.50"; -12 → "-£12.00". */
	public static String fmt(BigDecimal amount) {
		DecimalFormat df = new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.UK));
		BigDecimal scaled = amount.setScale(2, RoundingMode.HALF_UP);
		String digits = df.format(scaled.abs());
		return (scaled.signum() < 0 ? "-£" : "£") + digits;
	}
}
