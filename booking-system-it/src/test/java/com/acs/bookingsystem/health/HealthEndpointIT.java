package com.acs.bookingsystem.health;

import static org.assertj.core.api.Assertions.assertThat;

import com.acs.bookingsystem.BaseIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class HealthEndpointIT extends BaseIntegrationTest {

  @Autowired private TestRestTemplate restTemplate;

  @Test
  void givenNoCredentials_whenGetHealth_thenReturnsUpWithNoDetails() {
    ResponseEntity<String> response = restTemplate.getForEntity("/actuator/health", String.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getBody()).isEqualToIgnoringWhitespace("{\"status\":\"UP\"}");
  }

  @Test
  void givenNoCredentials_whenGetOtherActuatorEndpoints_thenNothingIsExposed() {
    for (String path :
        new String[] {"/actuator", "/actuator/env", "/actuator/beans", "/actuator/info"}) {
      ResponseEntity<String> response = restTemplate.getForEntity(path, String.class);

      assertThat(response.getStatusCode().value()).as(path).isIn(401, 403, 404);
    }
  }
}
