package com.invoicechecker.check;

import com.invoicechecker.model.InvoiceResult;

/** Maps to HTTP 409 with {"error": message, "result": InvoiceResult}. */
public class ConfirmBlockedException extends RuntimeException {

	private final InvoiceResult result;

	public ConfirmBlockedException(String message, InvoiceResult result) {
		super(message);
		this.result = result;
	}

	public InvoiceResult getResult() {
		return result;
	}
}
