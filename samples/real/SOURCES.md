# Real public sample invoices

These files are **not made up by this project**. They are public sample documents published in open-source repositories for testing invoice-reading software. They are used here as-is, only renamed, so that the demo runs on real documents. The SHA-256 prefix shows each file is unchanged from the original.

| File here | Original file | Source | Licence | SHA-256 (first 16) |
|---|---|---|---|---|
| R1_oyo_hotel_receipt_india.pdf | `oyo.pdf` | [invoice-x/invoice2data](https://github.com/invoice-x/invoice2data), `tests/compare/` | MIT | ca0ca71b47446882 |
| R2_aws_invoice_2014.pdf | `AmazonWebServices.pdf` | invoice-x/invoice2data, `tests/compare/` | MIT | 2e21d50f59a97b8c |
| R3_qualityhosting_2page_german.pdf | `QualityHosting.pdf` | invoice-x/invoice2data, `tests/compare/` | MIT | e33124038dfb87cc |
| R4_odoo_azure_interior_discounts.pdf | `AzureInterior.pdf` | invoice-x/invoice2data, `tests/compare/` | MIT | 0dc290329d39b385 |
| R5_microsoft_contoso_previous_balance.pdf | `sample-invoice.pdf` | [Azure-Samples/cognitive-services-REST-api-samples](https://github.com/Azure-Samples/cognitive-services-REST-api-samples), `curl/form-recognizer/` | MIT | c2ce1edcbb91cf8f |
| R6_microsoft_contoso_project_statement.pdf | `Invoice-6.pdf` | Azure-Samples/cognitive-services-REST-api-samples, `curl/form-recognizer/` | MIT | aaaffcf69aa5485f |
| R7_microsoft_contoso_simple_invoice.png | `simple-invoice.png` | Azure-Samples/cognitive-services-REST-api-samples, `curl/form-recognizer/` | MIT | 188ce55e7196be23 |

Left out on purpose: `FlipkartInvoice.pdf` from the same invoice2data folder, because it shows a private person's name and address.

The tool's real responses for these files (extraction and AI explanation) are in [`samples/results/real/`](../results/real/), and the findings are in [`docs/VERIFICATION_LOG.md`](../../docs/VERIFICATION_LOG.md).
