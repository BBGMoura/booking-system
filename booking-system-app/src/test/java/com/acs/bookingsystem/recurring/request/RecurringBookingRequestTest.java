package com.acs.bookingsystem.recurring.request;

import static org.assertj.core.api.Assertions.assertThat;

import com.acs.bookingsystem.booking.enums.Room;
import com.acs.bookingsystem.danceclass.enums.ClassType;
import com.acs.bookingsystem.recurring.enums.Frequency;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.Month;
import java.util.Collections;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class RecurringBookingRequestTest {

  private static Validator validator;

  @BeforeAll
  static void setUp() {
    validator = Validation.buildDefaultValidatorFactory().getValidator();
  }

  private RecurringBookingRequest withName(String name) {
    return new RecurringBookingRequest(
        name,
        Room.ASTAIRE,
        ClassType.PRACTICE,
        false,
        Frequency.WEEKLY,
        LocalDate.of(2027, Month.MARCH, 6),
        LocalDate.of(2027, Month.APRIL, 3),
        LocalTime.of(10, 0),
        LocalTime.of(11, 0),
        null);
  }

  private Set<String> invalidFields(RecurringBookingRequest request) {
    return validator.validate(request).stream()
        .map(ConstraintViolation::getPropertyPath)
        .map(Object::toString)
        .collect(java.util.stream.Collectors.toSet());
  }

  @Test
  void validRequest_hasNoViolations() {
    assertThat(validator.validate(withName("Practice"))).isEmpty();
  }

  @Test
  void blankOrMissingName_isRejected() {
    assertThat(invalidFields(withName(null))).containsExactly("name");
    assertThat(invalidFields(withName("   "))).containsExactly("name");
  }

  @Test
  void nameOf100Characters_isAccepted() {
    assertThat(validator.validate(withName("a".repeat(100)))).isEmpty();
  }

  @Test
  void nameOver100Characters_isRejected() {
    assertThat(invalidFields(withName("a".repeat(101)))).containsExactly("name");
  }

  @Test
  void theLengthIsCountedAfterTrimming() {
    assertThat(validator.validate(withName("  " + "a".repeat(100) + "  "))).isEmpty();
  }

  @Test
  void theNameIsStoredTrimmed() {
    assertThat(withName("  Practice  ").name()).isEqualTo("Practice");
  }

  @Test
  void missingRequiredFields_areRejected() {
    RecurringBookingRequest request =
        new RecurringBookingRequest(
            "Practice", null, null, false, null, null, null, null, null, null);

    assertThat(invalidFields(request))
        .containsExactlyInAnyOrder(
            "room", "classType", "frequency", "startDate", "endDate", "startTime", "endTime");
  }

  @Test
  void aNullExcludedDate_isRejected() {
    RecurringBookingRequest valid = withName("Practice");
    RecurringBookingRequest request =
        new RecurringBookingRequest(
            valid.name(),
            valid.room(),
            valid.classType(),
            valid.shareable(),
            valid.frequency(),
            valid.startDate(),
            valid.endDate(),
            valid.startTime(),
            valid.endTime(),
            Collections.singletonList(null));

    assertThat(validator.validate(request))
        .singleElement()
        .satisfies(
            violation ->
                assertThat(violation.getPropertyPath().toString()).startsWith("excludedDates[0]"));
  }
}
