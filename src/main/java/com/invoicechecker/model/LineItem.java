package com.invoicechecker.model;

/**
 * One invoice line. {@code lineTotal} is the line amount as printed (after any line discount).
 * {@code discount} is the line discount if a discount column is printed: an amount ("5.00") or a percentage ("10%").
 */
public record LineItem(String description, String quantity, String unitPrice,
		String vatRate, String lineTotal, Confidence confidence, boolean edited, String discount) {
}
