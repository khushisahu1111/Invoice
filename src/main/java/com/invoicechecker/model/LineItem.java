package com.invoicechecker.model;

public record LineItem(String description, String quantity, String unitPrice,
		String vatRate, String lineTotal, Confidence confidence, boolean edited) {
}
