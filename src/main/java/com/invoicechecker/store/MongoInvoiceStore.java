package com.invoicechecker.store;

import java.util.List;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

import com.invoicechecker.model.ConfirmedInvoice;

@Component
public class MongoInvoiceStore implements InvoiceStore {

	private final ConfirmedInvoiceRepository repository;

	public MongoInvoiceStore(ConfirmedInvoiceRepository repository) {
		this.repository = repository;
	}

	@Override
	public List<ConfirmedInvoice> findByVendorKey(String vendorKey) {
		return repository.findByVendorKey(vendorKey);
	}

	@Override
	public List<ConfirmedInvoice> findByInvoiceNumberKey(String invoiceNumberKey) {
		return repository.findByInvoiceNumberKey(invoiceNumberKey);
	}

	@Override
	public List<ConfirmedInvoice> findRecent(int limit) {
		return repository.findAll(PageRequest.of(0, limit, Sort.by(Sort.Direction.DESC, "confirmedAt"))).getContent();
	}

	@Override
	public ConfirmedInvoice save(ConfirmedInvoice invoice) {
		return repository.save(invoice);
	}
}
