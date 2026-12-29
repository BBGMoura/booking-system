package com.acs.bookingsystem.invoice.entity;

import com.acs.bookingsystem.invoice.enums.InvoiceKind;
import com.acs.bookingsystem.invoice.enums.InvoiceStatus;
import com.acs.bookingsystem.user.entity.User;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;
import lombok.*;

@Entity
@Getter
@Setter
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class Invoice {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(unique = true, nullable = false, updatable = false)
  private UUID uid;

  @Column(unique = true, nullable = false, updatable = false)
  private String number;

  @ManyToOne(optional = false)
  @JoinColumn(referencedColumnName = "id", nullable = false)
  private User user;

  @Column(nullable = false)
  private LocalDate periodStart;

  @Column(nullable = false)
  private LocalDate periodEnd;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false)
  private InvoiceKind kind;

  @Column(nullable = false)
  private BigDecimal total;

  @Column(nullable = false)
  private OffsetDateTime issuedAt;

  @Column(nullable = false)
  private LocalDate dueDate;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false)
  private InvoiceStatus status;

  private OffsetDateTime settledAt;

  @ManyToOne
  @JoinColumn(name = "settled_by_id", referencedColumnName = "id")
  private User settledBy;

  @PrePersist
  void prePersist() {
    if (uid == null) {
      uid = UUID.randomUUID();
    }
  }
}
