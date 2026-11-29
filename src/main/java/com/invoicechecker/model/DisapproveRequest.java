package com.invoicechecker.model;

import jakarta.validation.constraints.NotNull;

/** Body of POST /api/invoices/disapprove. The reason is required (at least 10 characters once trimmed). */
public record DisapproveRequest(@NotNull Extraction extraction, String fileName, String reason) {
}
