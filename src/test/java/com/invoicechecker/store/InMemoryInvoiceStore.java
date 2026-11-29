package com.invoicechecker.store;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import com.invoicechecker.model.ConfirmedInvoice;

/** Test-only fake of InvoiceStore backed by a List. */
public class InMemoryInvoiceStore implements InvoiceStore {

	private final List<ConfirmedInvoice> invoices = new ArrayList<>();
	private int nextId = 1;

	@Override
	public List<ConfirmedInvoice> findByVendorKey(String vendorKey) {
		return invoices.stream().filter(i -> Objects.equals(i.vendorKey(), vendorKey)).toList();
	}

	@Override
	public List<ConfirmedInvoice> findByInvoiceNumberKey(String invoiceNumberKey) {
		return invoices.stream().filter(i -> Objects.equals(i.invoiceNumberKey(), invoiceNumberKey)).toList();
	}

	@Override
	public List<ConfirmedInvoice> findRecent(int limit) {
		return invoices.stream()
				.sorted(Comparator.comparing(ConfirmedInvoice::confirmedAt).reversed())
				.limit(limit)
				.toList();
	}

	@Override
	public ConfirmedInvoice save(ConfirmedInvoice i) {
		ConfirmedInvoice saved = i.id() != null ? i : new ConfirmedInvoice("id-" + nextId++, i.vendorName(),
				i.vendorKey(), i.invoiceNumber(), i.invoiceNumberKey(), i.invoiceDate(), i.total(), i.currency(),
				i.statusAtConfirm(), i.checkCodes(), i.acknowledged(), i.overrideReason(), i.fileName(),
				i.confirmedAt(), i.decision(), i.disapprovalReason());
		invoices.removeIf(existing -> existing.id().equals(saved.id()));
		invoices.add(saved);
		return saved;
	}
}
