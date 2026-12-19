package com.tumipay;

import static com.tngtech.archunit.base.DescribedPredicate.describe;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

class ScaffoldArchitectureRulesTest {

  private static final String TECHNOLOGY_NAMES =
      "(?i).*(rabbit|sqs|sns|ibm|dynamo|aws|mysql|postgres|redis|mongo|rsocket|r2dbc|http|kms|s3|graphql|kafka).*";

  @Test
  void shouldEnforceGeneratedScaffoldRulesWithoutSwallowingViolations() {
    JavaClasses production =
        new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.tumipay");
    JavaClasses beans =
        production.that(
            describe(
                "application beans",
                (JavaClass type) ->
                    type.isAnnotatedWith("org.springframework.context.annotation.Configuration")
                        || type.isAnnotatedWith("org.springframework.stereotype.Component")
                        || type.isMetaAnnotatedWith("org.springframework.stereotype.Component")));

    assertThat(beans).isNotEmpty();
    assertThat(beans)
        .extracting(JavaClass::getName)
        .contains(
            "com.tumipay.api.filter.SecurityHeadersFilter",
            "com.tumipay.api.controller.OpenApiController",
            "com.tumipay.config.ApplicationConfiguration");
    classes().should().haveOnlyFinalFields().check(beans);

    JavaClasses domain =
        production.that(
            describe(
                "domain classes",
                (JavaClass type) ->
                    type.getPackageName().startsWith("com.tumipay.model")
                        || type.getPackageName().startsWith("com.tumipay.usecase")));
    if (!domain.isEmpty()) {
      for (JavaClass type : domain) {
        assertThat(type.getSimpleName()).doesNotMatch("(?i).*(dto|request|response)$");
        assertThat(type.getSimpleName()).doesNotMatch(TECHNOLOGY_NAMES);
      }
      fields().should().haveNameNotMatching(TECHNOLOGY_NAMES).check(domain);
    }

    JavaClasses useCases =
        domain.that(describe("use cases", type -> type.getSimpleName().endsWith("UseCase")));
    if (!useCases.isEmpty()) {
      classes().should().haveOnlyFinalFields().check(useCases);
    }
  }
}
