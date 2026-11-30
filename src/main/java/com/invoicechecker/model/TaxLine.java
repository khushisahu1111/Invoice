package com.invoicechecker.model;

/**
 * One tax line printed in the totals area, e.g. "VAT 20%", "CGST 9%", "SGST 9%", "IGST 18%", "Sales tax 8.875%".
 *
 * @param label         the tax name as printed (VAT, GST, CGST, SGST, IGST, Sales tax, ...)
 * @param rate          percentage as a plain number ("9", "8.875"), or null if not printed
 * @param taxableAmount the amount the tax was charged on, or null if not printed
 * @param amount        the tax amount
 */
public record TaxLine(String label, String rate, String taxableAmount, String amount) {
}
