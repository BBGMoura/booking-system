package com.acs.bookingsystem.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;

/** Runs V5 over the schema and bookings that V4 left, the way dev's database will meet it. */
class RecurringBookingMigrationIT {

  private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

  private static Connection connection;

  @BeforeAll
  static void migrateExistingData() throws SQLException {
    postgres.start();
    Flyway.configure()
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .target("4")
        .load()
        .migrate();
    connection =
        DriverManager.getConnection(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());

    execute(
        """
        INSERT INTO users (id, email, role, enabled) VALUES (1, 'a@test.com', 'ROLE_USER', TRUE);
        INSERT INTO users (id, email, role, enabled) VALUES (2, 'admin@test.com', 'ROLE_ADMIN', TRUE);
        INSERT INTO dance_class (id, class_type, price_per_hour, role) VALUES (1, 'PRIVATE', 10, 'ROLE_USER');
        INSERT INTO booking (id, booked_for_id, created_by_id, booking_type, room, dance_class_id, shareable, booked_from, booked_to, total_price)
          VALUES (1, 1, 1, 'PRIVATE', 'ASTAIRE', 1, FALSE, '2030-01-07T10:00:00Z', '2030-01-07T11:00:00Z', 10);
        """);

    Flyway.configure()
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .load()
        .migrate();
  }

  @AfterAll
  static void tearDown() throws SQLException {
    connection.close();
    postgres.stop();
  }

  private static void execute(String sql) throws SQLException {
    try (Statement statement = connection.createStatement()) {
      statement.execute(sql);
    }
  }

  private static String insert(String column, String value) {
    // A row that is valid unless the one column named here is overridden.
    String[] columns = {
      "name",
      "room",
      "booking_type",
      "shareable",
      "frequency",
      "start_time",
      "end_time",
      "start_date",
      "end_date",
      "booked_for_id",
      "created_by_id"
    };
    String[] defaults = {
      "'Practice'",
      "'ASTAIRE'",
      "'PRACTICE'",
      "FALSE",
      "'WEEKLY'",
      "'10:00'",
      "'11:00'",
      "'2030-01-05'",
      "'2030-02-02'",
      "1",
      "1"
    };
    StringBuilder names = new StringBuilder();
    StringBuilder values = new StringBuilder();
    for (int i = 0; i < columns.length; i++) {
      names.append(i == 0 ? "" : ", ").append(columns[i]);
      values.append(i == 0 ? "" : ", ").append(columns[i].equals(column) ? value : defaults[i]);
    }
    return "INSERT INTO recurring_booking (" + names + ") VALUES (" + values + ")";
  }

  private static void assertRejected(String sql, String constraint) {
    assertThatThrownBy(() -> execute(sql))
        .isInstanceOf(SQLException.class)
        .hasMessageContaining(constraint);
  }

  @Test
  void existingBookingsKeepWorkingAndAreNotInASeries() throws SQLException {
    try (Statement statement = connection.createStatement();
        ResultSet rs =
            statement.executeQuery("SELECT recurring_booking_id FROM booking WHERE id = 1")) {
      assertThat(rs.next()).isTrue();
      assertThat(rs.getObject(1)).isNull();
    }
  }

  @Test
  void aValidRowIsAccepted_andExcludedDatesDefaultToEmpty() throws SQLException {
    execute(insert("name", "'Valid'"));

    try (Statement statement = connection.createStatement();
        ResultSet rs =
            statement.executeQuery(
                "SELECT cardinality(excluded_dates), uid IS NOT NULL, created_at IS NOT NULL"
                    + " FROM recurring_booking WHERE name = 'Valid'")) {
      assertThat(rs.next()).isTrue();
      assertThat(rs.getInt(1)).isZero();
      assertThat(rs.getBoolean(2)).isTrue();
      assertThat(rs.getBoolean(3)).isTrue();
    }
  }

  @Test
  void aClosedRecurringBookingForTheStudioIsAccepted() {
    String closedForTheStudio =
        insert("booking_type", "'UNAVAILABLE'").replace("1, 1)", "NULL, 2)");

    assertThatCode(() -> execute(closedForTheStudio)).doesNotThrowAnyException();
  }

  @Test
  void theEndDateMustBeAfterTheStartDate() {
    assertRejected(insert("end_date", "'2030-01-05'"), "chk_recurring_booking_dates");
  }

  @Test
  void theEndTimeMustBeAfterTheStartTime() {
    assertRejected(insert("end_time", "'10:00'"), "chk_recurring_booking_times");
  }

  @Test
  void theFrequencyMustBeDailyOrWeekly() {
    assertRejected(insert("frequency", "'MONTHLY'"), "chk_recurring_booking_frequency");
  }

  @Test
  void theRoomMustBeOneBookingsCanUse() {
    assertRejected(insert("room", "'ATTIC'"), "chk_recurring_booking_room");
  }

  @Test
  void theBookingTypeIsNeverGroup() {
    assertRejected(insert("booking_type", "'GROUP'"), "chk_recurring_booking_type");
  }

  @Test
  void aPersonIsRequiredUnlessItIsClosed() {
    assertRejected(insert("booked_for_id", "NULL"), "chk_recurring_booking_studio_has_no_person");
  }

  @Test
  void closedIsNeverForAPerson() {
    assertRejected(
        insert("booking_type", "'UNAVAILABLE'"), "chk_recurring_booking_studio_has_no_person");
  }

  @Test
  void closedIsNeverShared() {
    assertRejected(
        insert("shareable", "TRUE")
            .replace("'PRACTICE'", "'UNAVAILABLE'")
            .replace("1, 1)", "NULL, 1)"),
        "chk_recurring_booking_closed_is_not_shared");
  }

  @Test
  void theNameIsRequiredAndAtMost100Characters() {
    assertRejected(insert("name", "NULL"), "name");
    assertRejected(insert("name", "'" + "a".repeat(101) + "'"), "value too long");
  }

  @Test
  void thePersonAndCreatorMustExist() {
    assertRejected(insert("booked_for_id", "999"), "fk_recurring_booking_user");
    assertRejected(insert("created_by_id", "999"), "fk_recurring_booking_created_by");
  }
}
