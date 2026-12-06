# Not run yet: there is no Cucumber in the build. Until there is, these scenarios are the spec, and
# LateCancellationIT checks them through the real endpoints. The exact-edge scenario is checked in
# LateCancellationRuleTest and BookingServiceTest, because the real clock can't hit an exact instant.

Feature: Late cancellation

  Background:
    Given the cancellation window in Settings is 24 hours

  Scenario: Cancelling inside the window is charged
    Given Ginger has a Private lesson starting in 2 hours
    When Ginger cancels it
    Then the cancellation is charged

  Scenario: Cancelling before the window is free
    Given Ginger has a Private lesson starting in 3 days
    When Ginger cancels it
    Then the cancellation is not charged

  Scenario: Cancelling exactly at the edge of the window is free
    Given Ginger has a Private lesson starting in exactly 24 hours
    When Ginger cancels it
    Then the cancellation is not charged

  Scenario: A window of 0 never charges
    Given the cancellation window in Settings is 0 hours
    And Ginger has a Private lesson starting in 1 hour
    When Ginger cancels it
    Then the cancellation is not charged

  Scenario: An Admin cancelling a person's booking late is still charged to them
    Given Ginger has a Private lesson starting in 2 hours
    When an Admin cancels it
    Then the cancellation is charged

  Scenario: Studio bookings are never charged
    Given the studio is Closed starting in 2 hours
    When an Admin cancels it
    Then the cancellation is not charged

  Scenario: A booking can only be cancelled once
    Given Ginger has cancelled her Private lesson
    When Ginger cancels it again
    Then she is told "This booking is already cancelled."
    And only the first cancellation is recorded

  Scenario: Two cancels at the same moment only cancel once
    Given Ginger has a Private lesson starting in 3 days
    When Ginger and an Admin cancel it at the same moment
    Then one cancel succeeds and the other is told "This booking is already cancelled."
    And only one cancellation is recorded

  Scenario: The booking shows when free cancellation ends
    Given Ginger has a Private lesson starting on 10 Jan at 18:00
    When Ginger views the booking
    Then it says she can cancel free until 9 Jan at 18:00

  Scenario: Free cancellation follows a change to Settings
    Given Ginger has a Private lesson starting on 10 Jan at 18:00
    When an Admin changes the cancellation window to 48 hours
    And Ginger views the booking
    Then it says she can cancel free until 8 Jan at 18:00

  Scenario: Studio bookings have no free-cancellation time
    Given the studio is Closed on 10 Jan at 18:00
    When an Admin views the booking
    Then it has no free-cancellation time
