package com.ticketing.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;

final class ModuleRules {

  private final String root;

  ModuleRules(String root) {
    this.root = root;
  }

  /** Only classes of the same module may use anything inside {@code <module>.internal}. */
  ArchRule internalPackagesAreModulePrivate() {
    return classes()
        .that()
        .resideInAPackage(root + ".*.internal..")
        .should(beUsedOnlyFromTheirOwnModule())
        .allowEmptyShould(true);
  }

  /** Module A -> B -> A makes it impossible to split either one into a service later. */
  ArchRule modulesAreFreeOfCycles() {
    return slices().matching(root + ".(*)..").should().beFreeOfCycles().allowEmptyShould(true);
  }

  private ArchCondition<JavaClass> beUsedOnlyFromTheirOwnModule() {
    return new ArchCondition<>("be used only from their own module") {
      @Override
      public void check(JavaClass internalClass, ConditionEvents events) {
        String ownModule = moduleOf(internalClass.getPackageName());
        for (Dependency use : internalClass.getDirectDependenciesToSelf()) {
          String callerModule = moduleOf(use.getOriginClass().getPackageName());
          if (!ownModule.equals(callerModule)) {
            events.add(SimpleConditionEvent.violated(use, use.getDescription()));
          }
        }
      }
    };
  }

  /** Returns the module name: the first package segment below the root. */
  String moduleOf(String packageName) {
    if (packageName.equals(root)) {
      return "";
    }
    String prefix = root + ".";
    if (!packageName.startsWith(prefix)) {
      return packageName;
    }
    String rest = packageName.substring(prefix.length());
    int dot = rest.indexOf('.');
    return dot < 0 ? rest : rest.substring(0, dot);
  }
}
