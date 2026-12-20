package com.ticketing.catalog.internal.api;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.List;

/**
 * No two sections of one venue may share a name: a seat is identified by (show, section NAME, row,
 * number). Put on the list field, so the error names the field "sections".
 */
@Documented
@Constraint(validatedBy = UniqueSectionNames.Validator.class)
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
public @interface UniqueSectionNames {
  String message() default "section names must be unique in a venue";

  Class<?>[] groups() default {};

  Class<? extends Payload>[] payload() default {};

  class Validator
      implements ConstraintValidator<UniqueSectionNames, List<CreateVenueRequest.SectionRequest>> {
    @Override
    public boolean isValid(
        List<CreateVenueRequest.SectionRequest> sections, ConstraintValidatorContext context) {
      if (sections == null) {
        return true; // "missing" is @NotEmpty's job: one rule, one check
      }
      long distinctNames =
          sections.stream().map(CreateVenueRequest.SectionRequest::name).distinct().count();
      return distinctNames == sections.size();
    }
  }
}
