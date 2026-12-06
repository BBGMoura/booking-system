package com.acs.bookingsystem.recurring.entity;

import com.acs.bookingsystem.booking.enums.Room;
import com.acs.bookingsystem.danceclass.enums.ClassType;
import com.acs.bookingsystem.recurring.enums.Frequency;
import com.acs.bookingsystem.user.entity.User;
import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@ToString
@Entity
@Getter
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class RecurringBooking {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "uid", unique = true, nullable = false, updatable = false)
  private UUID uid;

  @Column(nullable = false, length = 100)
  private String name;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false)
  private Room room;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false)
  private ClassType bookingType;

  private boolean shareable;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false)
  private Frequency frequency;

  @Column(nullable = false)
  private LocalTime startTime;

  @Column(nullable = false)
  private LocalTime endTime;

  @Column(nullable = false)
  private LocalDate startDate;

  @Column(nullable = false)
  private LocalDate endDate;

  @JdbcTypeCode(SqlTypes.ARRAY)
  @Column(nullable = false, columnDefinition = "date[]")
  private List<LocalDate> excludedDates;

  // Null means the recurring booking is for the studio.
  @ManyToOne
  @JoinColumn(referencedColumnName = "id")
  private User bookedFor;

  @ManyToOne
  @JoinColumn(referencedColumnName = "id", nullable = false)
  private User createdBy;

  @Column(nullable = false, updatable = false)
  private OffsetDateTime createdAt;

  public boolean isForStudio() {
    return bookedFor == null;
  }

  @PrePersist
  void prePersist() {
    if (uid == null) {
      uid = UUID.randomUUID();
    }
    if (createdAt == null) {
      createdAt = OffsetDateTime.now(ZoneOffset.UTC);
    }
  }
}
