package com.tumipay;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class ArchitectureBoundaryTest {

  private static JavaClasses productionClasses;

  @BeforeAll
  static void importProductionClasses() {
    productionClasses =
        new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.tumipay");
  }

  @Test
  void shouldInspectTheActualApplicationAndAdapterClasses() {
    assertThat(productionClasses)
        .extracting(type -> type.getName())
        .contains(
            "com.tumipay.MainApplication",
            "com.tumipay.api.contract.OpenApiController",
            "com.tumipay.persistence.registry.JpaAssetRegistry");
  }

  @Test
  void shouldKeepHttpEntryPointIndependentOfPersistenceAdapters() {
    noClasses()
        .that()
        .resideInAPackage("com.tumipay.api..")
        .should()
        .dependOnClassesThat()
        .resideInAPackage("com.tumipay.persistence..")
        .check(productionClasses);
  }

  @Test
  void shouldKeepPersistenceIndependentOfHttpEntryPoint() {
    noClasses()
        .that()
        .resideInAPackage("com.tumipay.persistence..")
        .should()
        .dependOnClassesThat()
        .resideInAPackage("com.tumipay.api..")
        .check(productionClasses);
  }

  @Test
  void shouldKeepDomainAndUseCasesIndependentOfFrameworksAndAdapters() {
    noClasses()
        .that()
        .resideInAnyPackage("com.tumipay.model..", "com.tumipay.usecase..")
        .should()
        .dependOnClassesThat()
        .resideOutsideOfPackages("java..", "com.tumipay.model..", "com.tumipay.usecase..")
        .check(productionClasses);
    noClasses()
        .that()
        .resideInAPackage("com.tumipay.model..")
        .should()
        .dependOnClassesThat()
        .resideInAPackage("com.tumipay.usecase..")
        .check(productionClasses);
  }

  @Test
  void shouldRejectFieldInjection() {
    noFields()
        .should()
        .beAnnotatedWith("org.springframework.beans.factory.annotation.Autowired")
        .check(productionClasses);
  }
}
