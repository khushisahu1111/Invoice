package com.invoicechecker.model;

import java.util.List;

/** What the AI returns, and what the browser sends back after edits. */
public record Extraction(
		DocumentType documentType,
		boolean multipleInvoices,
		Field vendorName, Field vendorAddress, Field vendorVatNumber,
		Field customerName,
		Field invoiceNumber, Field purchaseOrderNumber,
		Field invoiceDate, Field dueDate,
		Field currency,
		Field subtotal, Field vatAmount, Field total,
		List<LineItem> lineItems,
		List<String> aiNotes) {
}
