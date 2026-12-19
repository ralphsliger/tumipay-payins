package com.tumipay.persistence.fixture;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.junit.jupiter.api.Tag;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Tag(PostgreSqlIntegrationTest.TAG)
public @interface PostgreSqlIntegrationTest {
  String TAG = "integration";
}
