package com.invoicechecker.model;

import java.util.List;

/**
 * What the AI returns, and what the browser sends back after edits.
 * <p>
 * Field names kept from the UK-only version for compatibility: {@code vendorVatNumber} holds the supplier's tax
 * registration number of any kind (VAT number, GSTIN, ABN, EIN, TRN, USt-IdNr, ...) and {@code vatAmount} holds the
 * total tax (VAT, GST, CGST+SGST, IGST, sales tax, ...).
 */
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
		List<String> aiNotes,
		// Added for international invoices:
		Field supplierCountry,           // ISO 3166-1 alpha-2, e.g. "GB", "IN", "US"
		Field discount,                  // document-level discount, as a positive amount
		Field otherCharges,              // shipping / delivery / handling / other charges outside the line items
		Field roundingAdjustment,        // "Round off" / rounding line, signed
		List<TaxLine> taxLines,          // tax breakdown as printed (VAT 20%, CGST 9% + SGST 9%, IGST 18%, ...)
		Boolean pricesIncludeTax,        // true if line prices/totals already include tax; null if unclear
		List<String> invoiceNumbersFound // every distinct invoice number seen in the file
) {
}
