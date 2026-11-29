package com.invoicechecker.check;

import java.util.List;

import org.springframework.stereotype.Service;

import com.invoicechecker.model.Check;
import com.invoicechecker.model.Extraction;
import com.invoicechecker.model.InvoiceResult;

/** Runs all checks on an extraction and works out the status. Duplicate checks are added in phase 4. */
@Service
public class InvoiceCheckService {

	private final ValidationService validationService;
	private final StatusService statusService;

	public InvoiceCheckService(ValidationService validationService, StatusService statusService) {
		this.validationService = validationService;
		this.statusService = statusService;
	}

	public InvoiceResult run(String fileName, Extraction extraction, Long processingMs) {
		List<Check> checks = statusService.sort(validationService.validate(extraction));
		return new InvoiceResult(fileName, extraction, checks, List.of(), statusService.status(checks), processingMs);
	}
}
