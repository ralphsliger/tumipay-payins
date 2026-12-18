package com.tumipay.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class ApplicationConfigurationTest {

  @Test
  void shouldProvideUtcClockForExplicitUseCaseComposition() {
    ApplicationConfiguration configuration = new ApplicationConfiguration();

    Clock clock = configuration.clock();

    assertThat(clock.getZone()).isEqualTo(ZoneOffset.UTC);
  }
}
