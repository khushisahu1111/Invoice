package com.invoicechecker.check;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/** Lenient money parsing and currency-aware formatting. Parsed money is BigDecimal with scale 2. */
public final class Money {

	private static final Pattern NUMBER = Pattern.compile("^-?\\d+(\\.\\d+)?$");
	/**
	 * Unambiguous comma-decimal formats only: "1.234,56", "1.234.567", "12,50". A single dot group such as "1.234" or
	 * "0.005" stays a dot decimal (the AI is told to send dot decimals; some currencies have 3 decimals), and "1,234"
	 * stays a thousands comma.
	 */
	private static final Pattern EUROPEAN = Pattern.compile(
			"^\\(?-?(\\d{1,3}(\\.\\d{3})+,\\d+|\\d{1,3}(\\.\\d{3}){2,}|\\d+,\\d{1,2})\\)?$");
	private static final Map<String, String> SYMBOLS = Map.ofEntries(
			Map.entry("GBP", "£"), Map.entry("EUR", "€"), Map.entry("USD", "$"), Map.entry("INR", "₹"),
			Map.entry("JPY", "¥"), Map.entry("AUD", "A$"), Map.entry("CAD", "C$"), Map.entry("NZD", "NZ$"),
			Map.entry("SGD", "S$"), Map.entry("HKD", "HK$"));

	private Money() {
	}

	/**
	 * Strips currency symbols and codes, commas and spaces; "(12.00)" becomes -12.00. Returns the amount with scale 2,
	 * or empty if it isn't a plain number after that. (The AI is told to send plain decimals with a dot.)
	 */
	public static Optional<BigDecimal> parse(String text) {
		if (text == null) {
			return Optional.empty();
		}
		String s = text.replaceAll("[£€$¥₹]", "").replaceAll("\\b[A-Z]{3}\\b", "").replaceAll("\\s+", "");
		if (EUROPEAN.matcher(s).matches()) {
			s = s.replace(".", "").replace(",", "."); // "1.234,56" → "1234.56", "12,50" → "12.50"
		}
		s = s.replace(",", "");
		if (s.startsWith("(") && s.endsWith(")") && s.length() > 2) {
			s = "-" + s.substring(1, s.length() - 1);
		}
		if (!NUMBER.matcher(s).matches()) {
			return Optional.empty();
		}
		return Optional.of(new BigDecimal(s).setScale(2, RoundingMode.HALF_UP));
	}

	/**
	 * Like {@link #parse} but keeps every printed decimal, for unit prices such as 0.045 (parse would round it to
	 * 0.05 and break the line arithmetic).
	 */
	public static Optional<BigDecimal> parseExact(String text) {
		return parse(text).flatMap(rounded -> {
			String s = text.replaceAll("[£€$¥₹]", "").replaceAll("\\b[A-Z]{3}\\b", "").replaceAll("\\s+", "");
			if (EUROPEAN.matcher(s).matches()) {
				s = s.replace(".", "").replace(",", ".");
			}
			s = s.replace(",", "");
			if (s.startsWith("(") && s.endsWith(")") && s.length() > 2) {
				s = "-" + s.substring(1, s.length() - 1);
			}
			return NUMBER.matcher(s).matches() ? Optional.of(new BigDecimal(s)) : Optional.of(rounded);
		});
	}

	/** 1234.5 → "£1,234.50"; -12 → "-£12.00". */
	public static String fmt(BigDecimal amount) {
		return fmt(amount, "GBP");
	}

	/**
	 * Formats with the currency's symbol (or its code for less common currencies) and its usual decimals:
	 * GBP 1234.5 → "£1,234.50", INR 123456 → "₹1,23,456.00" (Indian grouping), JPY 1200 → "¥1,200",
	 * CHF 10 → "CHF 10.00". A null currency gives just the number ("1,234.50").
	 */
	public static String fmt(BigDecimal amount, String currency) {
		String code = currency == null ? null : currency.trim().toUpperCase();
		int usual = 2;
		if (code != null) {
			try {
				int d = Currency.getInstance(code).getDefaultFractionDigits();
				usual = d >= 0 ? d : 2;
			}
			catch (IllegalArgumentException e) {
				// unknown code: 2 decimals
			}
		}
		// The currency's usual decimals, unless the amount has more (a unit price of 0.045, or yen with sen).
		int actual = amount.stripTrailingZeros().scale();
		int digits = actual <= usual ? usual : Math.max(2, Math.min(4, actual));
		BigDecimal scaled = amount.setScale(digits, RoundingMode.HALF_UP);
		String plain = scaled.abs().toPlainString();
		String whole = plain.contains(".") ? plain.substring(0, plain.indexOf('.')) : plain;
		String fraction = plain.contains(".") ? plain.substring(plain.indexOf('.')) : "";
		String grouped = "INR".equals(code) ? groupIndian(whole) : groupThousands(whole);
		String prefix = code == null ? "" : SYMBOLS.getOrDefault(code, code + " ");
		return (scaled.signum() < 0 ? "-" : "") + prefix + grouped + fraction;
	}

	private static String groupThousands(String digits) {
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < digits.length(); i++) {
			if (i > 0 && (digits.length() - i) % 3 == 0) {
				sb.append(',');
			}
			sb.append(digits.charAt(i));
		}
		return sb.toString();
	}

	/** 12345678 → 1,23,45,678 (lakh / crore grouping). */
	private static String groupIndian(String digits) {
		if (digits.length() <= 3) {
			return digits;
		}
		String last3 = digits.substring(digits.length() - 3);
		String rest = digits.substring(0, digits.length() - 3);
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < rest.length(); i++) {
			if (i > 0 && (rest.length() - i) % 2 == 0) {
				sb.append(',');
			}
			sb.append(rest.charAt(i));
		}
		return sb + "," + last3;
	}
}
