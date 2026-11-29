package com.invoicechecker.model;

import java.time.Instant;
import java.util.List;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/** A confirmed invoice, stored in the Mongo collection "invoices". Only these count in duplicate checks. */
@Document("invoices")
public record ConfirmedInvoice(
		@Id String id,
		String vendorName, @Indexed String vendorKey,
		String invoiceNumber, @Indexed String invoiceNumberKey,
		String invoiceDate,      // ISO string
		String total,            // "1234.50" (string keeps it exact)
		String currency,
		Status statusAtConfirm,
		List<String> checkCodes,
		boolean acknowledged,
		String overrideReason,
		String fileName,
		Instant confirmedAt) {
}
