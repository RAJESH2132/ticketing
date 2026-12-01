package com.ticketing.architecture;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * Applies the module boundary rules (SPEC 0.6) to the real production code under com.ticketing.
 * Test classes (including the fixtures) are excluded, so only src/main is checked.
 */
@AnalyzeClasses(packages = "com.ticketing", importOptions = ImportOption.DoNotIncludeTests.class)
class ModuleBoundaryTest {

  private static final ModuleRules RULES = new ModuleRules("com.ticketing");

  @ArchTest
  static final ArchRule internal_packages_are_module_private =
      RULES.internalPackagesAreModulePrivate();

  @ArchTest static final ArchRule modules_are_free_of_cycles = RULES.modulesAreFreeOfCycles();
}
