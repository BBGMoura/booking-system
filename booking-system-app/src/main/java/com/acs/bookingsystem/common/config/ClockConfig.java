package com.acs.bookingsystem.common.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ClockConfig {

  // A bean so tests can pin "now" when checking whether a date has already started.
  @Bean
  public Clock clock() {
    return Clock.systemUTC();
  }
}
