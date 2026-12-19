package com.tumipay.api.fixture;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tumipay.api.config.StrictJsonConfiguration;
import org.springframework.http.converter.ByteArrayHttpMessageConverter;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;

public final class StrictJson {

  private StrictJson() {}

  public static ObjectMapper mapper() {
    Jackson2ObjectMapperBuilder builder = Jackson2ObjectMapperBuilder.json();
    StrictJsonConfiguration.configure(builder);
    return builder.build();
  }

  public static HttpMessageConverter<?>[] converters() {
    return new HttpMessageConverter<?>[] {
      new ByteArrayHttpMessageConverter(), new MappingJackson2HttpMessageConverter(mapper())
    };
  }
}
