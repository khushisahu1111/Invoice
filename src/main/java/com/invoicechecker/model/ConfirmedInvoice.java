package com.invoicechecker.model;

import java.time.Instant;
import java.util.List;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * An invoice the clerk has decided on, stored in the Mongo collection "invoices".
 * Approved invoices count in duplicate checks; disapproved ones only produce a "previously disapproved" warning.
 * {@code confirmedAt} is the time of the decision (approve or disapprove).
 */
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
		Instant confirmedAt,
		Decision decision,       // null on records saved before decisions existed = APPROVED
		String disapprovalReason) {
}
