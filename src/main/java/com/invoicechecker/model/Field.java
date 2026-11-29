package com.invoicechecker.model;

/**
 * One extracted value.
 *
 * @param value      normalised text value, or null if not found on the invoice
 * @param confidence AI self-reported; null is treated as LOW
 * @param sourceText exact text on the invoice it came from, or null
 * @param edited     true if the clerk changed it in the UI (AI never sets this)
 */
public record Field(String value, Confidence confidence, String sourceText, boolean edited) {

	public static Field missing() {
		return new Field(null, Confidence.LOW, null, false);
	}
}
