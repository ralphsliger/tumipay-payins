package com.tumipay;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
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
            "com.tumipay.api.controller.OpenApiController",
            "com.tumipay.persistence.adapter.JpaAssetRegistry");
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
        .resideInAPackage("com.tumipay.model..")
        .should()
        .dependOnClassesThat()
        .resideOutsideOfPackages("java..", "com.tumipay.model..")
        .check(productionClasses);
    noClasses()
        .that()
        .resideInAPackage("com.tumipay.usecase..")
        .should()
        .dependOnClassesThat()
        .resideOutsideOfPackages("java..", "com.tumipay.model..", "com.tumipay.usecase..", "lombok")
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
  void shouldWireOnlyPersistenceAdaptersAndPayloadContracts() {
    noClasses()
        .that()
        .resideOutsideOfPackage("com.tumipay.persistence..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage(
            "com.tumipay.persistence.repository..",
            "com.tumipay.persistence.entity..",
            "com.tumipay.persistence.mapper..",
            "com.tumipay.persistence.projection..",
            "com.tumipay.persistence.exception..")
        .check(productionClasses);
  }

  @Test
  void shouldKeepRestResponsibilitiesInTheirPackages() {
    classes()
        .that()
        .areAnnotatedWith("org.springframework.web.bind.annotation.RestController")
        .should()
        .resideInAPackage("com.tumipay.api.controller")
        .check(productionClasses);
    noClasses()
        .that()
        .resideInAnyPackage("com.tumipay.api.request..", "com.tumipay.api.response..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage("com.tumipay.api.controller..", "com.tumipay.api.mapper..")
        .check(productionClasses);
  }

  @Test
  void shouldKeepPersistenceResponsibilitiesInTheirPackages() {
    classes()
        .that()
        .areAnnotatedWith("jakarta.persistence.Entity")
        .should()
        .resideInAPackage("com.tumipay.persistence.entity")
        .check(productionClasses);
    noClasses()
        .that()
        .resideInAnyPackage(
            "com.tumipay.persistence.repository..",
            "com.tumipay.persistence.entity..",
            "com.tumipay.persistence.mapper..",
            "com.tumipay.persistence.projection..",
            "com.tumipay.persistence.payload..",
            "com.tumipay.persistence.exception..")
        .should()
        .dependOnClassesThat()
        .resideInAPackage("com.tumipay.persistence.adapter")
        .check(productionClasses);
  }

  @Test
  void shouldServeJsonWithoutServerRenderedViewsOrEventStreams() {
    noClasses()
        .should()
        .dependOnClassesThat()
        .resideInAPackage("org.springframework.web.servlet.view..")
        .orShould()
        .dependOnClassesThat()
        .areAssignableTo("org.springframework.web.servlet.View")
        .orShould()
        .dependOnClassesThat()
        .areAssignableTo("org.springframework.web.servlet.ModelAndView")
        .orShould()
        .dependOnClassesThat()
        .areAssignableTo(
            "org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter")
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
