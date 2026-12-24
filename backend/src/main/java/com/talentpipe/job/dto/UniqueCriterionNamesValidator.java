package com.talentpipe.job.dto;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Checks {@link UniqueCriterionNames}. Blank or missing names are left to {@code @NotBlank}. */
public class UniqueCriterionNamesValidator
        implements ConstraintValidator<UniqueCriterionNames, List<ScorecardRequest.Criterion>> {

    @Override
    public boolean isValid(List<ScorecardRequest.Criterion> criteria, ConstraintValidatorContext context) {
        if (criteria == null) {
            return true;
        }
        Set<String> seen = new HashSet<>();
        boolean valid = true;
        for (int index = 0; index < criteria.size(); index++) {
            String key = keyOf(criteria.get(index));
            if (key != null && !seen.add(key)) {
                if (valid) {
                    context.disableDefaultConstraintViolation();
                }
                valid = false;
                context.buildConstraintViolationWithTemplate(context.getDefaultConstraintMessageTemplate())
                        .addPropertyNode("name").inIterable().atIndex(index)
                        .addConstraintViolation();
            }
        }
        return valid;
    }

    /** The name as two criteria are compared: trimmed and lower-cased. {@code null} when there is none. */
    static String keyOf(ScorecardRequest.Criterion criterion) {
        if (criterion == null || criterion.name() == null || criterion.name().isBlank()) {
            return null;
        }
        return criterion.name().trim().toLowerCase(Locale.ROOT);
    }
}
