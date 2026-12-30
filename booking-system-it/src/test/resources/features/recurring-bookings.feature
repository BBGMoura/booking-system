# How recurring bookings are meant to work, written as scenarios.
#
# There is no Cucumber runner in this project. Each scenario is run as a component test
# (the whole app over HTTP against a real Postgres) named after the scenario. The line under each
# scenario says which test runs it:
#   RecurringBookingIT           – booking-system-it/.../booking/controller/RecurringBookingIT.java
#   RecurringBookingScenariosIT  – booking-system-it/.../booking/controller/RecurringBookingScenariosIT.java
#   RecurringBookingServiceTest  – unit test, for rules a running app can't easily reach
#
# Unless a scenario says otherwise: Settings allow 5 dates per recurring booking and 3 active
# recurring bookings per person, the Private lesson floor fee is 10 an hour, and times are in the
# studio's zone (Europe/London).

Feature: Recurring bookings
  A person books the same room at the same time on several dates in one go.
  Each date becomes a normal booking linked to the recurring booking.
  Dates that clash are skipped, excluded dates are never booked.

  Background:
    Given the Private lesson floor fee is 10 an hour
    And the Settings allow 5 dates and 3 active recurring bookings

  # ---------------------------------------------------------------- Preview

  Scenario: Preview shows every date, its state and the total
    Given someone else has booked the second Saturday
    When I preview a weekly Private lesson on 4 Saturdays, 10:00–11:00, excluding the third
    Then the dates are FREE, TAKEN, EXCLUDED, FREE
    And 2 dates are bookable and the total is 20
    And nothing is saved
    # RecurringBookingIT.previewShowsTheStatesAndTotalAndSavesNothing

  Scenario: A TAKEN date says why it can't be booked
    Given an admin has made the studio Closed on the first date
    When I preview a weekly series over that date
    Then the first date is TAKEN with a message and the code BOOKING_CONFLICT
    And the other dates are FREE
    # RecurringBookingScenariosIT.takenDateSaysWhy

  Scenario: A daily series is priced per date
    When I preview a daily Private lesson on 3 days, 12:00–13:30
    Then each date costs 15 and the total is 45
    # RecurringBookingScenariosIT.dailySeriesIsPricedPerDate

  Scenario: Preview already refuses a person at the active limit
    Given I have 3 active recurring bookings
    When I preview another
    Then I get 400 "You already have 3 recurring bookings. Cancel one to make another."
    # RecurringBookingScenariosIT.previewRefusesAPersonAtTheActiveLimit

  # ---------------------------------------------------------------- Create

  Scenario: Create books the free dates and skips the clashes
    Given someone else has booked the second Saturday
    When I create a weekly series on 3 Saturdays
    Then I get 201 with 2 booked dates and 1 skipped date (BOOKING_CONFLICT)
    And the room calendar shows my bookings with the recurring booking's name
    And nobody can book over one of my dates afterwards
    # RecurringBookingIT.createSkipsARealClash_showsInTheScheduleWithItsName_andBlocksALaterBooking

  Scenario: Excluded dates are stored once and never booked
    When I create a weekly series of 4 Saturdays excluding the third Saturday twice
    And the name has spaces around it
    Then the third Saturday is excluded once, on the response and on the stored recurring booking
    And no booking exists on the third Saturday
    And the name is stored without the spaces
    # RecurringBookingScenariosIT.excludedDatesAreStoredOnceAndNeverBooked

  Scenario: Each booking in the series shows the recurring booking's name
    When I create a recurring booking called "Tango practice"
    Then My bookings and each booking's detail show "Tango practice"
    # RecurringBookingScenariosIT.excludedDatesAreStoredOnceAndNeverBooked

  Scenario: If no date can be booked, nothing is saved
    Given every date of the series is already taken
    When I create it
    Then I get 400 INVALID_RECURRING_BOOKING_REQUEST
    And no recurring booking and no booking is saved
    # RecurringBookingIT.createWhenNothingIsBookableReturns400AndSavesNothing

  Scenario: The time stays the same across a clock change
    When I create a weekly series 10:00–11:00 on the Saturdays either side of the March clock change
    Then every booking starts at 10:00 London time
    And in UTC they start at 10:00 before the change and 09:00 after it
    # RecurringBookingScenariosIT.timeStaysTheSameAcrossTheClockChange

  Scenario: Summer opening hours are the studio's local time
    Given the studio opens 09:00–19:00 on weekdays
    When I book a Monday in June at 09:00, as a single booking and as a recurring booking
    Then both are booked
    And both are refused at 19:00, when the studio has closed
    # RecurringBookingScenariosIT.summerOpeningHoursAreTheStudiosLocalTime

  Scenario: A series can start on 29 February
    When I create a weekly series from 29 February to 7 March
    Then both dates are booked
    # RecurringBookingScenariosIT.seriesCanStartOn29February

  Scenario: A shared series skips a date that is already full
    Given 3 people already share the room on the second Saturday
    When I create a shared weekly series on 3 Saturdays
    Then the second Saturday is skipped (BOOKING_SHAREABLE_LIMIT) and the other 2 are booked
    # RecurringBookingScenariosIT.sharedSeriesSkipsAFullDate

  Scenario: Cancelling one date frees only that date
    Given I have a recurring booking on 2 Saturdays
    When someone else tries to cancel the first date, they get 404
    And I cancel the first date
    Then someone else can book the first Saturday, but not the second
    # RecurringBookingScenariosIT.cancellingOneDateFreesOnlyThatDate

  Scenario: Two people booking the same room and dates at once never double book
    When two people create the same series in the same room at the same moment
    Then one gets 201 and the other gets 400 because nothing is left
    And each date has exactly one booking
    # RecurringBookingScenariosIT.twoPeopleAtOnceNeverDoubleBook

  # ---------------------------------------------------------------- Who it's for

  Scenario: An admin's recurring Closed is for the studio and costs nothing
    When an admin creates a recurring Closed
    Then it is for the Studio, every booking costs 0
    And it doesn't count towards the admin's active recurring bookings
    # RecurringBookingIT.adminsRecurringClosedIsForTheStudio_blocksOthers_andIsNeverCounted

  Scenario: A recurring Closed isn't held to the 5 dates
    When an admin creates a daily recurring Closed for 14 days
    Then all 14 dates are booked
    # RecurringBookingScenariosIT.recurringClosedIsNotHeldToTheDateLimit

  Scenario: An admin's own room hire counts like anyone's
    When an admin creates a recurring Private lesson
    Then it is for the admin, priced at the floor fee, and counts as 1 active
    # RecurringBookingScenariosIT.adminsOwnRoomHireCountsLikeAnyones

  Scenario: Only admins can make a recurring Closed
    When a user asks for a recurring Closed
    Then they get 403
    # RecurringBookingIT.aUserAskingForRecurringClosedGets403

  # ---------------------------------------------------------------- Active limit

  Scenario: A fourth active recurring booking is refused
    Given I have 3 active recurring bookings
    When I create a fourth
    Then I get 400 and the limits show 3 of 3
    # RecurringBookingIT.aFourthActiveRecurringBookingIsRejected_andLimitsCountsThem

  Scenario: A series stops counting once every date is cancelled
    Given I have 3 active recurring bookings
    When I cancel every date of one of them
    Then the limits show 2 and I can create another
    # RecurringBookingIT.aCancelledSeriesNoLongerCounts

  Scenario: A series still counts while any date is left
    Given I have a recurring booking with 2 dates
    When I cancel one date
    Then it still counts as active
    # RecurringBookingScenariosIT.aSeriesStillCountsWhileAnyDateIsLeft

  Scenario: Two creates at once can't get past the limit
    Given I have 2 active recurring bookings
    When I create two more at the same moment, in different rooms
    Then exactly one is created
    # RecurringBookingIT.twoCreatesAtOnceWithTwoActiveLetOnlyOneThrough

  # ---------------------------------------------------------------- Rules (nothing is ever saved)

  Scenario Outline: A request that breaks a rule is refused before any date is booked
    When I create a recurring booking where <rule is broken>
    Then I get <status> with the code <code>
    And the message is "<message>" if one is given
    And no recurring booking is saved
    # RecurringBookingScenariosIT.ruleBreakingRequestsAreRefusedAndSaveNothing

    Examples:
      | rule is broken                               | status | code                              | message                                                                 |
      | the start date is in the past                | 400    | INVALID_RECURRING_BOOKING_REQUEST | The start date can't be in the past.                                    |
      | the end date is the start date               | 400    | INVALID_RECURRING_BOOKING_REQUEST | The end date must be after the start date.                              |
      | there are 6 weekly dates                     | 400    | INVALID_RECURRING_BOOKING_REQUEST | A recurring booking can have up to 5 dates. The last one can be <day>.  |
      | there are 6 daily dates                      | 400    | INVALID_RECURRING_BOOKING_REQUEST | A recurring booking can have up to 5 dates. The last one can be <day>.  |
      | the daily end date is 20 years away          | 400    | INVALID_RECURRING_BOOKING_REQUEST |                                                                         |
      | an excluded date isn't one of the dates      | 400    | INVALID_RECURRING_BOOKING_REQUEST | <day> is not one of the dates in this recurring booking.                |
      | a recurring Closed is longer than a year     | 400    | INVALID_RECURRING_BOOKING_REQUEST | Closed can repeat for up to a year. The last date can be <day>.         |
      | an excluded date is empty                    | 400    | VALIDATION_ERROR                  |                                                                         |
      | it starts before opening (08:00)             | 400    | BOOKING_TIME_INVALID              | Booking time is not within opening hours.                               |
      | the end time is before the start time        | 400    | BOOKING_TIME_INVALID              |                                                                         |
      | it's a Group class                           | 400    | INVALID_BOOKING_REQUEST           | Group classes are booked through timetables.                            |
      | an admin's Closed is shared                  | 400    | INVALID_BOOKING_REQUEST           | Closed can't be shared.                                                 |
      | the name is blank                            | 400    | VALIDATION_ERROR                  |                                                                         |
      | the name is 101 characters                   | 400    | VALIDATION_ERROR                  |                                                                         |
      | the frequency is lowercase "weekly"          | 400    | INVALID_FORMAT                    |                                                                         |
      | the room is missing                          | 400    | VALIDATION_ERROR                  |                                                                         |

  Scenario: The booking type has no floor fee
    Given there is no active floor fee for Other
    When I create a recurring booking of type Other
    Then I get 404 INVALID_DANCE_CLASS_REQUEST, the same as a single booking
    # RecurringBookingServiceTest.create_passesOnTheFloorFeeErrors (and the curl smoke test)

  Scenario: The first date has already started
    When I create a series whose first date is today at a time that has passed
    Then I get 400 "The first date has already started."
    # RecurringBookingServiceTest.rejectsAFirstDateThatHasAlreadyStarted

  Scenario: Closed days in a daily series are skipped and don't count
    Given the studio has no opening hours on Sundays
    When I preview a daily series over a weekend
    Then Sunday is CLOSED and doesn't count towards the 5 dates
    # RecurringBookingServiceTest.preview_marksClosedDaysOfADailySeries, closedDaysDontCountTowardsTheLimit

  # ---------------------------------------------------------------- Access

  Scenario: Signed-out requests are refused
    When I call preview, limits or create without signing in
    Then I get 403
    # RecurringBookingIT.signedOutRequestsAreRefused, RecurringBookingScenariosIT.signedOutRequestsAreRefusedEverywhere
