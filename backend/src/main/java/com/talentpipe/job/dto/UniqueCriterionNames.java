package com.talentpipe.job.dto;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * No two criteria of a scorecard share a name, ignoring case and surrounding
 * spaces. Each repeat is reported on its own name field
 * ({@code criteria[2].name}), so a form can mark the exact row.
 */
@Documented
@Constraint(validatedBy = UniqueCriterionNamesValidator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface UniqueCriterionNames {

    String message() default "Each criterion needs a different name.";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
