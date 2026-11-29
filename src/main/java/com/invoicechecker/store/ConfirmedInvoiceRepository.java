package com.invoicechecker.store;

import java.util.List;

import org.springframework.data.mongodb.repository.MongoRepository;

import com.invoicechecker.model.ConfirmedInvoice;

public interface ConfirmedInvoiceRepository extends MongoRepository<ConfirmedInvoice, String> {

	List<ConfirmedInvoice> findByVendorKey(String vendorKey);

	List<ConfirmedInvoice> findByInvoiceNumberKey(String invoiceNumberKey);
}
