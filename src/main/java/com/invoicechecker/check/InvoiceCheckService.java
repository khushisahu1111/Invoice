package com.invoicechecker.check;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.invoicechecker.check.DuplicateService.DuplicateResult;
import com.invoicechecker.model.Check;
import com.invoicechecker.model.ConfirmRequest;
import com.invoicechecker.model.ConfirmedInvoice;
import com.invoicechecker.model.Decision;
import com.invoicechecker.model.DisapproveRequest;
import com.invoicechecker.model.Extraction;
import com.invoicechecker.model.Field;
import com.invoicechecker.model.InvoiceResult;
import com.invoicechecker.model.Severity;
import com.invoicechecker.model.Status;
import com.invoicechecker.store.InvoiceStore;
import com.invoicechecker.web.BadRequestException;

/** Runs all checks (validation + duplicates), works out the status, and applies the confirm rules (§6). */
@Service
public class InvoiceCheckService {

	/** BLOCK codes that can never be overridden: the data itself has to be fixed first. */
	private static final Set<String> NON_OVERRIDABLE =
			Set.of("NOT_AN_INVOICE", "MULTIPLE_INVOICES", "MISSING_REQUIRED", "UNREADABLE_AMOUNT", "UNREADABLE_DATE");

	private final ValidationService validationService;
	private final DuplicateService duplicateService;
	private final StatusService statusService;
	private final InvoiceStore store;
	private final Clock clock;

	public InvoiceCheckService(ValidationService validationService, DuplicateService duplicateService,
			StatusService statusService, InvoiceStore store, Clock clock) {
		this.validationService = validationService;
		this.duplicateService = duplicateService;
		this.statusService = statusService;
		this.store = store;
		this.clock = clock;
	}

	public InvoiceResult run(String fileName, Extraction extraction, Long processingMs) {
		List<Check> all = new ArrayList<>(validationService.validate(extraction));
		DuplicateResult duplicates = duplicateService.check(extraction);
		all.addAll(duplicates.checks());
		List<Check> checks = statusService.sort(all);
		return new InvoiceResult(fileName, extraction, checks, duplicates.matches(), statusService.status(checks),
				processingMs);
	}

	/** Re-runs every check on the server (never trusts the browser's status), applies the rules, then saves. */
	public ConfirmedInvoice confirm(ConfirmRequest request) {
		Extraction e = request.extraction();
		InvoiceResult result = run(request.fileName(), e, null);
		String reason = request.overrideReason() == null ? null : request.overrideReason().trim();

		if (result.status() == Status.REVIEW && !request.acknowledged()) {
			throw new BadRequestException("Tick the box to confirm you have checked the highlighted fields.");
		}
		if (result.status() == Status.BLOCKED) {
			boolean fixable = result.checks().stream()
					.anyMatch(c -> c.severity() == Severity.BLOCK && NON_OVERRIDABLE.contains(c.code()));
			if (fixable) {
				throw new ConfirmBlockedException(
						"This invoice can't be confirmed until the blocking problems are fixed.", result);
			}
			if (reason == null || reason.length() < 10) {
				throw new ConfirmBlockedException(
						"Blocked invoices need an override reason (at least 10 characters).", result);
			}
		}

		String vendorName = val(e.vendorName());
		String invoiceNumber = val(e.invoiceNumber());
		ConfirmedInvoice invoice = new ConfirmedInvoice(
				null,
				vendorName, Normalizer.vendorKey(vendorName),
				invoiceNumber, Normalizer.invoiceNumberKey(invoiceNumber),
				val(e.invoiceDate()),
				Money.parse(val(e.total())).map(t -> t.toPlainString()).orElse(null),
				val(e.currency()),
				result.status(),
				result.checks().stream().map(Check::code).toList(),
				request.acknowledged(),
				reason == null || reason.isEmpty() ? null : reason,
				request.fileName(),
				Instant.now(clock),
				Decision.APPROVED,
				null);
		return store.save(invoice);
	}

	/**
	 * The clerk rejects the invoice. Always allowed (whatever the status), but a reason is required.
	 * The checks are re-run on the server so the record shows what the tool found at the time.
	 */
	public ConfirmedInvoice disapprove(DisapproveRequest request) {
		String reason = request.reason() == null ? "" : request.reason().trim();
		if (reason.length() < 10) {
			throw new BadRequestException("Give a reason for disapproving (at least 10 characters).");
		}
		Extraction e = request.extraction();
		InvoiceResult result = run(request.fileName(), e, null);
		String vendorName = val(e.vendorName());
		String invoiceNumber = val(e.invoiceNumber());
		ConfirmedInvoice invoice = new ConfirmedInvoice(
				null,
				vendorName, Normalizer.vendorKey(vendorName),
				invoiceNumber, Normalizer.invoiceNumberKey(invoiceNumber),
				val(e.invoiceDate()),
				Money.parse(val(e.total())).map(t -> t.toPlainString()).orElse(null),
				val(e.currency()),
				result.status(),
				result.checks().stream().map(Check::code).toList(),
				false,
				null,
				request.fileName(),
				Instant.now(clock),
				Decision.DISAPPROVED,
				reason);
		return store.save(invoice);
	}

	private static String val(Field f) {
		return f == null ? null : f.value();
	}
}
