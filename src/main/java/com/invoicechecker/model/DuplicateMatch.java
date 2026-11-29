package com.invoicechecker.model;

import java.time.Instant;

public record DuplicateMatch(String id, String vendorName, String invoiceNumber,
		String invoiceDate, String total, Instant confirmedAt, MatchType matchType) {
}
