package com.acs.bookingsystem.invoice.controller;

import static org.hamcrest.Matchers.equalTo;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.acs.bookingsystem.invoice.service.InvoiceBillingService;
import com.acs.bookingsystem.security.config.SecurityConfig;
import com.acs.bookingsystem.security.util.JwtUtil;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(InvoiceAdminController.class)
@Import({SecurityConfig.class, InvoiceAdminControllerTest.FixedClock.class})
class InvoiceAdminControllerTest {

  private static final String URL = "/api/v1/admin/invoices/run";

  @TestConfiguration
  static class FixedClock {
    @Bean
    Clock clock() {
      return Clock.fixed(Instant.parse("2027-02-10T12:00:00Z"), ZoneOffset.UTC);
    }
  }

  @Autowired private MockMvc mockMvc;

  @MockitoBean private JwtUtil jwtUtil;
  @MockitoBean private AuthenticationProvider authenticationProvider;
  @MockitoBean private InvoiceBillingService billingService;

  @Test
  @WithMockUser(roles = "ADMIN")
  void adminRunsTheInvoicesAndGetsTheCount() throws Exception {
    when(billingService.run(LocalDate.of(2027, 2, 1))).thenReturn(3);

    mockMvc
        .perform(post(URL).param("until", "2027-02-01"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.invoicesMade", equalTo(3)));

    verify(billingService).run(LocalDate.of(2027, 2, 1));
  }

  @Test
  @WithMockUser(roles = "USER")
  void aUserIsForbidden() throws Exception {
    mockMvc.perform(post(URL).param("until", "2027-02-01")).andExpect(status().isForbidden());

    verifyNoInteractions(billingService);
  }

  @Test
  @WithMockUser(roles = "ADMIN")
  void aBadDateIsRejected() throws Exception {
    mockMvc.perform(post(URL).param("until", "2027-13-01")).andExpect(status().isBadRequest());
    mockMvc.perform(post(URL).param("until", "February")).andExpect(status().isBadRequest());

    verifyNoInteractions(billingService);
  }

  @Test
  @WithMockUser(roles = "ADMIN")
  void aMissingDateIsRejected() throws Exception {
    mockMvc.perform(post(URL)).andExpect(status().isBadRequest());
  }

  @Test
  @WithMockUser(roles = "ADMIN")
  void aDateInTheFutureIsRejected() throws Exception {
    mockMvc.perform(post(URL).param("until", "2027-03-01")).andExpect(status().isBadRequest());

    verifyNoInteractions(billingService);
  }
}
