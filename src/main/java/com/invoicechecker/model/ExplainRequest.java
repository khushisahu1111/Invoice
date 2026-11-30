package com.invoicechecker.model;

import jakarta.validation.constraints.NotNull;

/** Body of POST /api/invoices/explain. The server re-runs the checks; it never trusts checks sent by the browser. */
public record ExplainRequest(@NotNull Extraction extraction, String fileName) {
}
