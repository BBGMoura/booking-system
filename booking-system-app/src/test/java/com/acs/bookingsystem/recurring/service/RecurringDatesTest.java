package com.acs.bookingsystem.recurring.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.acs.bookingsystem.booking.service.validation.ScheduleProperties;
import com.acs.bookingsystem.recurring.enums.Frequency;
import com.acs.bookingsystem.recurring.service.RecurringDates.SeriesDate;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.Month;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

class RecurringDatesTest {

  // 2027-03-06 is a Saturday.
  private static final LocalDate SAT_6_MAR = LocalDate.of(2027, Month.MARCH, 6);

  private ScheduleProperties schedule(boolean sundayOpen) {
    ScheduleProperties props = new ScheduleProperties();
    props.setWeekday(hours("09:00", "19:00"));
    props.setSaturday(hours("09:30", "19:30"));
    props.setSunday(sundayOpen ? hours("11:00", "17:00") : null);
    return props;
  }

  private ScheduleProperties.DayTime hours(String opening, String closing) {
    ScheduleProperties.DayTime dayTime = new ScheduleProperties.DayTime();
    dayTime.setOpening(LocalTime.parse(opening));
    dayTime.setClosing(LocalTime.parse(closing));
    return dayTime;
  }

  private List<LocalDate> dates(List<SeriesDate> series) {
    return series.stream().map(SeriesDate::date).toList();
  }

  @Test
  void weekly_includesTheEndDateWhenItFallsOnTheWeekday() {
    var dates =
        new RecurringDates(schedule(true))
            .dates(Frequency.WEEKLY, SAT_6_MAR, SAT_6_MAR.plusWeeks(3), 10);

    assertThat(dates(dates))
        .containsExactly(
            SAT_6_MAR, SAT_6_MAR.plusWeeks(1), SAT_6_MAR.plusWeeks(2), SAT_6_MAR.plusWeeks(3));
  }

  @Test
  void weekly_endsOnTheLastMatchingWeekdayBeforeAnEndDateThatIsNotOne() {
    var dates =
        new RecurringDates(schedule(true))
            .dates(Frequency.WEEKLY, SAT_6_MAR, SAT_6_MAR.plusWeeks(3).minusDays(1), 10);

    assertThat(dates(dates))
        .containsExactly(SAT_6_MAR, SAT_6_MAR.plusWeeks(1), SAT_6_MAR.plusWeeks(2));
  }

  @Test
  void weekly_neverMarksADateClosed() {
    var dates =
        new RecurringDates(schedule(false))
            .dates(
                Frequency.WEEKLY,
                LocalDate.of(2027, Month.MARCH, 7),
                LocalDate.of(2027, Month.MARCH, 21),
                10);

    assertThat(dates).hasSize(3).noneMatch(SeriesDate::closed);
  }

  @Test
  void daily_coversEveryDayFromStartToEndInclusive() {
    var dates =
        new RecurringDates(schedule(true))
            .dates(Frequency.DAILY, SAT_6_MAR, SAT_6_MAR.plusDays(5), 10);

    assertThat(dates).hasSize(6).noneMatch(SeriesDate::closed);
  }

  @Test
  void daily_marksDaysTheStudioIsClosedWithoutDroppingThem() {
    var dates =
        new RecurringDates(schedule(false))
            .dates(Frequency.DAILY, SAT_6_MAR, SAT_6_MAR.plusDays(5), 10);

    assertThat(dates).hasSize(6);
    assertThat(dates.stream().filter(SeriesDate::closed).map(SeriesDate::date))
        .containsExactly(LocalDate.of(2027, Month.MARCH, 7));
  }

  @Test
  void daily_stopsOnceItHasOneMoreOpenDateThanTheLimit() {
    var dates =
        new RecurringDates(schedule(false))
            .dates(Frequency.DAILY, SAT_6_MAR, SAT_6_MAR.plusYears(50), 5);

    assertThat(dates.stream().filter(d -> !d.closed())).hasSize(6);
  }

  @Test
  void weekly_stopsOnceItHasOneMoreDateThanTheLimit() {
    var dates =
        new RecurringDates(schedule(true))
            .dates(Frequency.WEEKLY, SAT_6_MAR, SAT_6_MAR.plusYears(50), 5);

    assertThat(dates).hasSize(6);
  }

  @Test
  void daily_whenTheStudioIsNeverOpen_returnsNoDatesAtAll() {
    ScheduleProperties props = new ScheduleProperties();

    var dates =
        new RecurringDates(props).dates(Frequency.DAILY, SAT_6_MAR, SAT_6_MAR.plusYears(50), 5);

    assertThat(dates).isEmpty();
  }

  @Test
  void startsOnA29thOfFebruary() {
    LocalDate leapDay = LocalDate.of(2028, Month.FEBRUARY, 29);

    var dates =
        new RecurringDates(schedule(true))
            .dates(Frequency.WEEKLY, leapDay, leapDay.plusWeeks(2), 5);

    assertThat(dates(dates))
        .containsExactly(
            leapDay, LocalDate.of(2028, Month.MARCH, 7), LocalDate.of(2028, Month.MARCH, 14));
  }

  @Test
  void at_keepsTheSameLocalTimeAcrossAClockChange() {
    RecurringDates recurringDates = new RecurringDates(schedule(true));
    LocalTime ten = LocalTime.of(10, 0);

    // Clocks go forward on Sunday 28 March 2027.
    OffsetDateTime before = recurringDates.at(LocalDate.of(2027, Month.MARCH, 27), ten);
    OffsetDateTime after = recurringDates.at(LocalDate.of(2027, Month.APRIL, 3), ten);

    assertThat(before.getOffset()).isEqualTo(ZoneOffset.UTC);
    assertThat(after.getOffset()).isEqualTo(ZoneOffset.ofHours(1));
    assertThat(after.toLocalTime()).isEqualTo(ten);
  }
}
