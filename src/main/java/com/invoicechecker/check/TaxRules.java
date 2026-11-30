package com.invoicechecker.check;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import com.invoicechecker.model.Extraction;
import com.invoicechecker.model.Field;

/**
 * Country knowledge used by the checks: which country an invoice is from, what its tax is called, which tax rates
 * are standard there, how numeric dates are written, and what a valid tax registration number looks like.
 * Countries not listed still get every arithmetic check; only the "is this a standard rate" and tax-number format
 * checks are skipped.
 */
public final class TaxRules {

	public enum TaxIdResult { VALID, BAD_FORMAT, BAD_CHECK_DIGIT, UNKNOWN_COUNTRY }

	/** India's GST 2.0 slabs (5 / 18 / 40) apply to supplies on or after this date. */
	static final LocalDate INDIA_GST_2 = LocalDate.of(2025, 9, 22);

	private static final Map<String, String> CURRENCY_COUNTRY = Map.ofEntries(
			Map.entry("GBP", "GB"), Map.entry("INR", "IN"), Map.entry("AUD", "AU"), Map.entry("NZD", "NZ"),
			Map.entry("SGD", "SG"), Map.entry("AED", "AE"), Map.entry("SAR", "SA"), Map.entry("JPY", "JP"),
			Map.entry("CHF", "CH"), Map.entry("CAD", "CA"), Map.entry("ZAR", "ZA"), Map.entry("USD", "US"));

	private static final Map<String, String> TAX_NAME = Map.ofEntries(
			Map.entry("IN", "GST"), Map.entry("AU", "GST"), Map.entry("NZ", "GST"), Map.entry("SG", "GST"),
			Map.entry("CA", "GST/HST"), Map.entry("US", "sales tax"), Map.entry("JP", "consumption tax"));

	/** Standard and reduced rates in common use (percent). Sources: national tax authorities, Nov 2026. */
	private static final Map<String, List<String>> RATES = Map.ofEntries(
			Map.entry("GB", List.of("0", "5", "20")),
			Map.entry("IE", List.of("0", "4.8", "9", "13.5", "23")),
			Map.entry("DE", List.of("0", "7", "19")),
			Map.entry("FR", List.of("0", "2.1", "5.5", "10", "20")),
			Map.entry("ES", List.of("0", "4", "10", "21")),
			Map.entry("IT", List.of("0", "4", "5", "10", "22")),
			Map.entry("NL", List.of("0", "9", "21")),
			Map.entry("BE", List.of("0", "6", "12", "21")),
			Map.entry("CH", List.of("0", "2.6", "3.8", "8.1")),
			Map.entry("AU", List.of("0", "10")),
			Map.entry("NZ", List.of("0", "15")),
			Map.entry("AE", List.of("0", "5")),
			Map.entry("SA", List.of("0", "15")),
			Map.entry("JP", List.of("0", "8", "10")),
			Map.entry("ZA", List.of("0", "15")));
	private static final List<String> INDIA_BEFORE_GST_2 = List.of("0", "0.1", "0.25", "1.5", "3", "5", "12", "18", "28");
	private static final List<String> INDIA_GST_2_RATES = List.of("0", "0.1", "0.25", "1.5", "3", "5", "18", "40");

	private static final Pattern GSTIN = Pattern.compile("^\\d{2}[A-Z]{5}\\d{4}[A-Z][1-9A-Z]Z[0-9A-Z]$");
	private static final String BASE36 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
	private static final Map<String, Pattern> EU_VAT = Map.ofEntries(
			Map.entry("DE", Pattern.compile("^(DE)?\\d{9}$")),
			Map.entry("FR", Pattern.compile("^(FR)?[0-9A-Z]{2}\\d{9}$")),
			Map.entry("NL", Pattern.compile("^(NL)?\\d{9}B\\d{2}$")),
			Map.entry("IE", Pattern.compile("^(IE)?(\\d{7}[A-W][A-I]?|\\d[A-Z+*]\\d{5}[A-W])$")),
			Map.entry("ES", Pattern.compile("^(ES)?[A-Z0-9]\\d{7}[A-Z0-9]$")),
			Map.entry("IT", Pattern.compile("^(IT)?\\d{11}$")),
			Map.entry("BE", Pattern.compile("^(BE)?[01]\\d{9}$")));

	private TaxRules() {
	}

	/**
	 * The supplier's country: what the AI read, else what the tax number shows (GB..., a GSTIN, DE..., an ABN),
	 * else what the currency suggests (GBP → GB, INR → IN, ...). Empty if none of these say.
	 */
	public static Optional<String> country(Extraction e) {
		Optional<String> fromDocument = countryWithoutCurrency(e);
		if (fromDocument.isPresent()) {
			return fromDocument;
		}
		String cur = val(e.currency());
		return cur == null ? Optional.empty() : Optional.ofNullable(CURRENCY_COUNTRY.get(cur.toUpperCase(Locale.ROOT)));
	}

	/** The country of the currency's main user (GBP → GB, AUD → AU, USD → US), or null. */
	public static String currencyCountry(String currency) {
		return currency == null ? null : CURRENCY_COUNTRY.get(currency.toUpperCase(Locale.ROOT));
	}

	/** The supplier's country from the AI or the tax number only, never from the currency. */
	public static Optional<String> countryWithoutCurrency(Extraction e) {
		String c = val(e.supplierCountry());
		if (c != null && c.matches("^[A-Za-z]{2}$")) {
			return Optional.of(c.toUpperCase(Locale.ROOT));
		}
		String id = compact(val(e.vendorVatNumber()));
		if (id != null) {
			if (GSTIN.matcher(id).matches()) {
				return Optional.of("IN");
			}
			if (id.matches("^GB(\\d{9}|\\d{12})$")) {
				return Optional.of("GB");
			}
			for (String eu : EU_VAT.keySet()) {
				if (id.startsWith(eu) && EU_VAT.get(eu).matcher(id).matches()) {
					return Optional.of(eu);
				}
			}
		}
		return Optional.empty();
	}

	/** "United Kingdom", "India", ... (falls back to the code). */
	public static String countryName(String code) {
		String name = Locale.of("", code).getDisplayCountry(Locale.UK);
		return name == null || name.isBlank() || name.equalsIgnoreCase(code) ? code : name;
	}

	/** For sentences: "the United Kingdom", "the United States", "India". */
	public static String inCountry(String code) {
		return switch (code) {
			case "GB", "US", "NL", "AE", "PH", "CZ" -> "the " + countryName(code);
			default -> countryName(code);
		};
	}

	/** What the tax is usually called there: VAT, GST, sales tax, ... */
	public static String taxName(String country) {
		return country == null ? "tax" : TAX_NAME.getOrDefault(country, "VAT");
	}

	/** Standard and reduced rates for the country at the invoice date; empty if we don't know the country's rates. */
	public static Optional<List<BigDecimal>> standardRates(String country, LocalDate invoiceDate) {
		if (country == null) {
			return Optional.empty();
		}
		List<String> rates;
		if ("IN".equals(country)) {
			rates = invoiceDate != null && invoiceDate.isBefore(INDIA_GST_2) ? INDIA_BEFORE_GST_2 : INDIA_GST_2_RATES;
		}
		else if ("SG".equals(country)) {
			int year = invoiceDate == null ? 2026 : invoiceDate.getYear();
			rates = List.of("0", year >= 2024 ? "9" : year == 2023 ? "8" : "7");
		}
		else {
			rates = RATES.get(country);
		}
		return rates == null ? Optional.empty() : Optional.of(rates.stream().map(BigDecimal::new).toList());
	}

	/** True where numeric dates are written month first (03/04/2026 = 4 March). */
	public static boolean monthFirst(String country) {
		return "US".equals(country);
	}

	/** Checks the supplier's tax registration number for the country, including check digits where we know them. */
	public static TaxIdResult checkTaxId(String country, String raw) {
		String id = compact(raw);
		if (id == null || country == null) {
			return TaxIdResult.UNKNOWN_COUNTRY;
		}
		switch (country) {
			case "GB":
				return id.matches("^(GB)?(\\d{9}|\\d{12})$") ? TaxIdResult.VALID : TaxIdResult.BAD_FORMAT;
			case "IN":
				if (!GSTIN.matcher(id).matches()) {
					return TaxIdResult.BAD_FORMAT;
				}
				return luhnMod36Valid(id) ? TaxIdResult.VALID : TaxIdResult.BAD_CHECK_DIGIT;
			case "AU":
				String abn = id.replaceFirst("^ABN", "");
				if (!abn.matches("^\\d{11}$")) {
					return TaxIdResult.BAD_FORMAT;
				}
				return abnValid(abn) ? TaxIdResult.VALID : TaxIdResult.BAD_CHECK_DIGIT;
			default:
				Pattern p = EU_VAT.get(country);
				if (p == null) {
					return TaxIdResult.UNKNOWN_COUNTRY;
				}
				return p.matcher(id).matches() ? TaxIdResult.VALID : TaxIdResult.BAD_FORMAT;
		}
	}

	/** What a valid number looks like, for messages. */
	public static String taxIdFormat(String country) {
		return switch (country) {
			case "GB" -> "GB followed by 9 or 12 digits";
			case "IN" -> "a 15-character GSTIN, e.g. 27AAPFU0939F1ZV";
			case "AU" -> "an 11-digit ABN";
			default -> "the " + countryName(country) + " VAT number format";
		};
	}

	/** The name of a tax registration number in that country, for messages. */
	public static String taxIdName(String country) {
		if (country == null) {
			return "tax number";
		}
		return switch (country) {
			case "IN" -> "GSTIN";
			case "AU" -> "ABN";
			case "US" -> "tax ID";
			default -> "VAT number";
		};
	}

	/** Luhn mod 36 over the whole GSTIN (as python-stdnum's luhn.validate with a base-36 alphabet). */
	static boolean luhnMod36Valid(String s) {
		int n = BASE36.length();
		int sum = 0;
		for (int i = 0; i < s.length(); i++) {
			int v = BASE36.indexOf(s.charAt(s.length() - 1 - i));
			if (v < 0) {
				return false;
			}
			if (i % 2 == 1) {
				int d = v * 2;
				v = d / n + d % n;
			}
			sum += v;
		}
		return sum % n == 0;
	}

	/** ABN: subtract 1 from the first digit, weight 10,1,3,...,19, sum divisible by 89. */
	static boolean abnValid(String abn) {
		int[] weights = { 10, 1, 3, 5, 7, 9, 11, 13, 15, 17, 19 };
		int sum = 0;
		for (int i = 0; i < 11; i++) {
			int d = abn.charAt(i) - '0';
			if (i == 0) {
				d -= 1;
			}
			sum += d * weights[i];
		}
		return sum % 89 == 0;
	}

	static String compact(String raw) {
		if (raw == null) {
			return null;
		}
		String s = raw.toUpperCase(Locale.ROOT).replaceAll("[\\s.\\-/]", "");
		return s.isEmpty() ? null : s;
	}

	private static String val(Field f) {
		return f == null ? null : f.value();
	}
}
