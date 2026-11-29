package com.invoicechecker.model;

import java.util.List;

/** One rule result. {@code fields} holds the UI field names to highlight. */
public record Check(String code, Severity severity, String message, List<String> fields) {
}
