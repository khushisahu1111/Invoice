package com.invoicechecker.model;

/** The clerk's final call on an invoice. Records saved before this existed have no decision: treat null as APPROVED. */
public enum Decision { APPROVED, DISAPPROVED }
