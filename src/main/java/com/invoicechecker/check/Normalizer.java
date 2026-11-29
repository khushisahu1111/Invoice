package com.invoicechecker.check;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/** Keys for duplicate matching (BACKEND_SPEC §5.1). */
public final class Normalizer {

	private static final Set<String> VENDOR_STOP_WORDS =
			Set.of("ltd", "limited", "plc", "llp", "inc", "co", "company", "the", "and");

	private Normalizer() {
	}

	/** "INV-0042", "inv 42", "0042", "Invoice No. 42" → "42". */
	public static String invoiceNumberKey(String number) {
		if (number == null || number.isBlank()) {
			return null;
		}
		String cleaned = number.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
		String withoutPrefix = cleaned.replaceFirst("^(INVOICE|INV)(NUMBER|NO)?", "");
		String key = withoutPrefix.isEmpty() ? cleaned : withoutPrefix;
		key = key.replaceFirst("^0+(?=.)", "");
		return key.isEmpty() ? null : key;
	}

	/** "ACME Ltd.", "Acme Limited", "The Acme Company" → "acme". */
	public static String vendorKey(String vendorName) {
		if (vendorName == null || vendorName.isBlank()) {
			return null;
		}
		String s = vendorName.toLowerCase(Locale.ROOT).replace("&", " and ").replaceAll("[^a-z0-9 ]", " ");
		String key = Arrays.stream(s.trim().split("\\s+"))
				.filter(w -> !w.isEmpty() && !VENDOR_STOP_WORDS.contains(w))
				.collect(Collectors.joining(" "));
		return key.isEmpty() ? null : key;
	}
}
