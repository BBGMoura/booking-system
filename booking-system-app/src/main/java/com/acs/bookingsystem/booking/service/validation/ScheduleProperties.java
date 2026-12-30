package com.acs.bookingsystem.booking.service.validation;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.ZoneId;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "schedule")
@Getter
@Setter
public class ScheduleProperties {
  private DayTime weekday;
  private DayTime saturday;
  private DayTime sunday;

  /**
   * Opening hours are wall-clock times in this zone, so a weekly slot stays put across clock
   * changes.
   */
  private ZoneId zone = ZoneId.of("Europe/London");

  /** A day with no opening hours configured is a day the studio is closed. */
  public DayTime hoursOn(DayOfWeek day) {
    return switch (day) {
      case SATURDAY -> saturday;
      case SUNDAY -> sunday;
      default -> weekday;
    };
  }

  public boolean isClosedOn(DayOfWeek day) {
    DayTime hours = hoursOn(day);
    return hours == null || hours.getOpening() == null || hours.getClosing() == null;
  }

  @Getter
  @Setter
  public static class DayTime {
    private LocalTime opening;
    private LocalTime closing;
  }
}
