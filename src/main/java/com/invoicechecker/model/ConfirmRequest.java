package com.invoicechecker.model;

import jakarta.validation.constraints.NotNull;

public record ConfirmRequest(@NotNull Extraction extraction, String fileName,
		boolean acknowledged, String overrideReason) {
}
