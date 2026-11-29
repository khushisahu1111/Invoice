package com.invoicechecker.store;

import java.util.List;

import com.invoicechecker.model.ConfirmedInvoice;

/** Where confirmed invoices are kept. MongoInvoiceStore in the app, InMemoryInvoiceStore in tests. */
public interface InvoiceStore {

	List<ConfirmedInvoice> findByVendorKey(String vendorKey);

	List<ConfirmedInvoice> findByInvoiceNumberKey(String invoiceNumberKey);

	/** Newest confirmedAt first. */
	List<ConfirmedInvoice> findRecent(int limit);

	ConfirmedInvoice save(ConfirmedInvoice invoice);
}
