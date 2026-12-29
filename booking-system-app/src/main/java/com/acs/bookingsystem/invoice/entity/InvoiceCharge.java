package com.acs.bookingsystem.invoice.entity;

import com.acs.bookingsystem.booking.entity.Booking;
import com.acs.bookingsystem.invoice.enums.InvoiceChargeKind;
import com.acs.bookingsystem.user.entity.User;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;
import lombok.*;

/** One booking billed on an invoice. Its date, room and type are read from the booking. */
@Entity
@Getter
@Setter
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class InvoiceCharge {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(unique = true, nullable = false, updatable = false)
  private UUID uid;

  @ManyToOne(optional = false)
  @JoinColumn(referencedColumnName = "id", nullable = false)
  private Invoice invoice;

  @OneToOne(optional = false)
  @JoinColumn(referencedColumnName = "id", nullable = false)
  private Booking booking;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false)
  private InvoiceChargeKind kind;

  @Column(nullable = false)
  private BigDecimal amount;

  private OffsetDateTime waivedAt;

  @ManyToOne
  @JoinColumn(name = "waived_by_id", referencedColumnName = "id")
  private User waivedBy;

  @PrePersist
  void prePersist() {
    if (uid == null) {
      uid = UUID.randomUUID();
    }
  }
}
