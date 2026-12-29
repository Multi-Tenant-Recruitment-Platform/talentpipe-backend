package com.talentpipe.common.util;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.util.regex.Pattern;

/**
 * Validates phone numbers against an explicit safe character allowlist and
 * 7–15 digits after stripping separators (prevents HTML/markup smuggling).
 */
public class PhoneValidator implements ConstraintValidator<ValidPhone, String> {

    private static final int MIN_DIGITS = 7;
    private static final int MAX_DIGITS = 15;
    private static final Pattern ALLOWED_CHARS = Pattern.compile("^[+()\\s\\d.-]{7,25}$");

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        return isValidPhone(value);
    }

    public static boolean isValidPhone(String value) {
        if (value == null || value.isBlank()) {
            return true;
        }
        String trimmed = value.trim();
        if (!ALLOWED_CHARS.matcher(trimmed).matches()) {
            return false;
        }
        String digitsOnly = trimmed.replaceAll("\\D", "");
        return digitsOnly.length() >= MIN_DIGITS && digitsOnly.length() <= MAX_DIGITS;
    }
}
