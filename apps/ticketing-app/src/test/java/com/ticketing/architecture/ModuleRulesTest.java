package com.ticketing.architecture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import org.junit.jupiter.api.Test;

class ModuleRulesTest {

  private static final String FIXTURES = "com.ticketing.architecture.fixtures";

  @Test
  void should_fail_when_moduleAccessesAnotherModulesInternalPackage() {
    // 1. Load the compiled fixture classes
    JavaClasses classes = new ClassFileImporter().importPackages(FIXTURES + ".internalaccess");

    // 2. Build the rule for that fake root package
    ModuleRules rules = new ModuleRules(FIXTURES + ".internalaccess");

    // 3. Checking the rule must throw, and name both classes involved
    assertThatThrownBy(() -> rules.internalPackagesAreModulePrivate().check(classes))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("OrderService")
        .hasMessageContaining("PaymentRepository");
  }

  @Test
  void should_returnFirstSegmentBelowRoot_when_resolvingModule() {
    ModuleRules rules = new ModuleRules("com.ticketing");

    assertThat(rules.moduleOf("com.ticketing.booking")).isEqualTo("booking");
    assertThat(rules.moduleOf("com.ticketing.booking.internal")).isEqualTo("booking");
    assertThat(rules.moduleOf("com.ticketing.payments.internal.db")).isEqualTo("payments");
    assertThat(rules.moduleOf("com.ticketing")).isEqualTo("");
    assertThat(rules.moduleOf("org.springframework.boot")).isEqualTo("org.springframework.boot");
  }

  @Test
  void should_pass_when_modulesUseOnlyEachOthersPublicApi() {
    JavaClasses classes = new ClassFileImporter().importPackages(FIXTURES + ".compliant");
    ModuleRules rules = new ModuleRules(FIXTURES + ".compliant");

    assertThatCode(
            () -> {
              rules.internalPackagesAreModulePrivate().check(classes);
              rules.modulesAreFreeOfCycles().check(classes);
            })
        .doesNotThrowAnyException();
  }

  @Test
  void should_fail_when_modulesDependOnEachOtherInACycle() {
    JavaClasses classes = new ClassFileImporter().importPackages(FIXTURES + ".cycle");
    ModuleRules rules = new ModuleRules(FIXTURES + ".cycle");

    assertThatThrownBy(() -> rules.modulesAreFreeOfCycles().check(classes))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("Cycle detected");
  }
}
