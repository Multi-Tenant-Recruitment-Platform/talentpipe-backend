package com.talentpipe.tenant.dto;

import com.talentpipe.common.util.AllowedValues;
import com.talentpipe.common.util.ValidPhone;
import com.talentpipe.common.util.ValidTaxonomyList;
import com.talentpipe.common.util.ValidUrl;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * Request body for {@code PATCH /api/v1/tenant}.
 *
 * <p>Contains only the fields that COMPANY_ADMIN may edit. Identity and billing
 * fields ({@code id}, {@code subdomain}, {@code planTier}, {@code status}) are
 * deliberately absent — the service layer ignores any attempt to update them
 * through a different channel (e.g. raw SQL), and Jackson simply discards
 * unknown fields in the request body.</p>
 *
 * <p>Validation constraints mirror the frontend rules in {@code companyProfile.ts}
 * and are the server-side source of truth. See {@code ProfileNormalizer} for
 * the normalization that runs after validation and before persistence.</p>
 *
 * <p>All optional fields accept {@code null}, which means "clear this value".
 * An empty string is treated as null by the normalizer.</p>
 *
 * <h3>List field taxonomy</h3>
 * <ul>
 *   <li><strong>Checkbox-driven</strong> ({@code benefits}): validated against
 *       a {@link AllowedValues} whitelist that matches the fixed frontend
 *       checkboxes ({@link ProfileTaxonomy}). Unknown values are rejected
 *       with 400; accepted values are canonicalized to the casing declared
 *       there before persistence.</li>
 *   <li><strong>Tag-input</strong> ({@code officeLocations},
 *       {@code departments}): validated with {@link ValidTaxonomyList} — max
 *       50 entries, max 100 characters per entry.</li>
 * </ul>
 */
public record UpdateCompanyProfileRequest(

        // ---- required fields
        @NotBlank(message = "name is required")
        @Size(max = 255, message = "name must be at most 255 characters")
        String name,

        // ---- branding
        @Size(max = 140, message = "tagline must be at most 140 characters")
        String tagline,

        // ---- company info
        // Keep in sync with ProfileTaxonomy.INDUSTRIES (ProfileTaxonomyDriftTest guards this).
        @AllowedValues(
                value = {
                        "Information Technology",
                        "Finance & Banking",
                        "Healthcare",
                        "Education",
                        "Retail & E-commerce",
                        "Manufacturing",
                        "Hospitality & Leisure",
                        "Construction & Engineering",
                        "Logistics & Transport",
                        "Other"
                },
                message = "Choose an industry from the list.")
        String industry,

        @Size(max = 100, message = "companyType must be at most 100 characters")
        String companyType,

        @Size(max = 100, message = "size must be at most 100 characters")
        String size,

        @Min(value = 1800, message = "foundedYear must be 1800 or later")
        @com.talentpipe.common.util.MaxCurrentYear(message = "foundedYear must not be a future year")
        Integer foundedYear,

        @Size(max = 1000, message = "description must be at most 1000 characters")
        String description,

        @Size(max = 400, message = "mission must be at most 400 characters")
        String mission,

        @Size(max = 400, message = "vision must be at most 400 characters")
        String vision,

        @Size(max = 255, message = "legalName must be at most 255 characters")
        String legalName,

        @Size(max = 60, message = "registrationNumber must be at most 60 characters")
        String registrationNumber,

        // ---- localisation
        @Size(max = 100, message = "timezone must be at most 100 characters")
        String timezone,

        @Size(max = 64, message = "currency must be at most 64 characters")
        String currency,

        @Size(max = 10, message = "language must be at most 10 characters")
        String language,

        // ---- contact
        @NotBlank(message = "email is required")
        @Email(message = "email must be a valid email address")
        @Size(max = 255, message = "email must be at most 255 characters")
        String email,

        @Email(message = "hrEmail must be a valid email address")
        @Size(max = 255, message = "hrEmail must be at most 255 characters")
        String hrEmail,

        @ValidPhone
        String phone,

        @ValidPhone
        String alternativePhone,

        @ValidUrl
        @Size(max = 2048, message = "website must be at most 2048 characters")
        String website,

        @ValidUrl
        @Size(max = 2048, message = "linkedinUrl must be at most 2048 characters")
        String linkedinUrl,

        @ValidUrl
        @Size(max = 2048, message = "facebookUrl must be at most 2048 characters")
        String facebookUrl,

        @ValidUrl
        @Size(max = 2048, message = "twitterUrl must be at most 2048 characters")
        String twitterUrl,

        @ValidUrl
        @Size(max = 2048, message = "instagramUrl must be at most 2048 characters")
        String instagramUrl,

        // ---- location
        @Size(max = 120, message = "city must be at most 120 characters")
        String city,

        @Size(max = 120, message = "state must be at most 120 characters")
        String state,

        @Size(max = 60, message = "postalCode must be at most 60 characters")
        String postalCode,

        @Size(max = 120, message = "country must be at most 120 characters")
        String country,

        // ---- checkbox-driven list: fixed options only.
        // Keep in sync with ProfileTaxonomy.BENEFITS (ProfileTaxonomyDriftTest guards this).
        @AllowedValues(
                value = {
                        "REMOTE_HYBRID",
                        "FLEXIBLE_HOURS",
                        "HEALTH_INSURANCE",
                        "TRAINING",
                        "PAID_LEAVE",
                        "PARENTAL_LEAVE",
                        "PERFORMANCE_BONUS",
                        "STOCK_OPTIONS",
                        "WELLBEING",
                        "TRANSPORT",
                        "MEALS",
                        "RELOCATION",
                        "CAREER_DEVELOPMENT"
                },
                message = "benefits contains an unrecognised option")
        List<String> benefits,

        // ---- free-text tag-input lists (max 50 entries, max 100 chars each)
        @ValidTaxonomyList
        List<String> officeLocations,

        @ValidTaxonomyList
        List<String> departments,

        // ---- industries besides the main one (same options; null = none)
        @Size(max = ProfileTaxonomy.MAX_ADDITIONAL_INDUSTRIES,
                message = "Choose at most " + ProfileTaxonomy.MAX_ADDITIONAL_INDUSTRIES + " more industries.")
        @AllowedValues(
                value = {
                        "Information Technology",
                        "Finance & Banking",
                        "Healthcare",
                        "Education",
                        "Retail & E-commerce",
                        "Manufacturing",
                        "Hospitality & Leisure",
                        "Construction & Engineering",
                        "Logistics & Transport",
                        "Other"
                },
                message = "Choose industries from the list.")
        List<String> additionalIndustries
) {
}
