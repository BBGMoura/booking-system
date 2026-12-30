package com.acs.bookingsystem.common.email;

import lombok.AllArgsConstructor;
import org.simplejavamail.api.mailer.Mailer;
import org.simplejavamail.api.mailer.config.TransportStrategy;
import org.simplejavamail.mailer.MailerBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@AllArgsConstructor
public class MailConfig {

  // Emails are sent while the user's request waits, so an unreachable server must fail quickly
  // instead of holding the page for the library's 60-second default.
  private static final int TIMEOUT_MILLIS = 10_000;

  private final EmailProperties emailProperties;

  @Bean
  public Mailer mailer() {
    String configuredUsername = emailProperties.getSmtp().getUsername();
    String username =
        configuredUsername == null || configuredUsername.isBlank()
            ? emailProperties.getSender().getAddress()
            : configuredUsername;
    return MailerBuilder.withSMTPServer(
            emailProperties.getSmtp().getServer(),
            emailProperties.getSmtp().getPort(),
            username,
            emailProperties.getSender().getPassword())
        .withTransportStrategy(
            TransportStrategy.valueOf(emailProperties.getSmtp().getTransportStrategy()))
        .withSessionTimeout(TIMEOUT_MILLIS)
        .buildMailer();
  }
}
