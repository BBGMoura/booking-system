package com.acs.bookingsystem.booking.service.validation;

import com.acs.bookingsystem.booking.repository.BookingRepository;
import com.acs.bookingsystem.booking.request.BookingRequest;
import com.acs.bookingsystem.settings.service.StudioSettingsService;
import java.util.List;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class BookingValidator {

  private final BookingTimeValidator timeValidator;
  private final List<BookingValidatorRule> rules;

  public BookingValidator(
      ScheduleProperties scheduleProperties,
      BookingRepository bookingRepository,
      StudioSettingsService settingsService) {
    this.timeValidator = new BookingTimeValidator(scheduleProperties);
    this.rules =
        List.of(
            timeValidator,
            new NonShareableConflictValidator(bookingRepository),
            new ShareabilityLimitValidator(bookingRepository, settingsService));
  }

  /**
   * Only the time rules. A recurring booking's times are the same on every date, so they are
   * checked once rather than once per date.
   */
  public Optional<ValidationFailure> validateTimes(BookingRequest request) {
    return timeValidator.validate(request);
  }

  public Optional<ValidationFailure> validate(BookingRequest request) {
    Optional<ValidationFailure> result =
        rules.stream()
            .map(rule -> rule.validate(request))
            .filter(Optional::isPresent)
            .map(Optional::get)
            .findFirst();
    result.ifPresent(f -> log.warn("Invalid booking request: {} for {}", f.message(), request));
    return result;
  }
}
