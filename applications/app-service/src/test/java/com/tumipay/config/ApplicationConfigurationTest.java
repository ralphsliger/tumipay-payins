package com.tumipay.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class ApplicationConfigurationTest {

  @Test
  void shouldProvideUtcClockForExplicitUseCaseComposition() {
    var configuration = new ApplicationConfiguration();

    var clock = configuration.clock();

    assertThat(clock.getZone()).isEqualTo(ZoneOffset.UTC);
  }
}
