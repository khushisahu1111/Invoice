package com.invoicechecker.model;

import java.util.List;

/** Response of /extract and /validate. {@code processingMs} is null for /validate. */
public record InvoiceResult(String fileName, Extraction extraction, List<Check> checks,
		List<DuplicateMatch> duplicates, Status status, Long processingMs) {
}
