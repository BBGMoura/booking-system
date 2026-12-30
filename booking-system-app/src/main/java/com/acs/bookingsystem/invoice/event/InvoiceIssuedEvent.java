package com.acs.bookingsystem.invoice.event;

import java.util.UUID;
import lombok.Getter;
import org.springframework.context.ApplicationEvent;

/** Published once an invoice is committed, so listeners never see one that was rolled back. */
@Getter
public class InvoiceIssuedEvent extends ApplicationEvent {

  private final UUID invoiceUid;
  private final UUID userUid;

  public InvoiceIssuedEvent(Object source, UUID invoiceUid, UUID userUid) {
    super(source);
    this.invoiceUid = invoiceUid;
    this.userUid = userUid;
  }
}
