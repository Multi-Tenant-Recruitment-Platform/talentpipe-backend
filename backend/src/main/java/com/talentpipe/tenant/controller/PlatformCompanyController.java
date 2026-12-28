package com.talentpipe.tenant.controller;

import com.talentpipe.security.UserPrincipal;
import com.talentpipe.tenant.dto.CompanyActionRequest;
import com.talentpipe.tenant.dto.CompanySuspensionLogResponse;
import com.talentpipe.tenant.dto.PlatformCompanyResponse;
import com.talentpipe.tenant.service.PlatformCompanyService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Platform-owner (SUPER_ADMIN) company controls (S10-BE1.1): list, suspend and
 * reactivate companies, and read each company's suspension audit trail. No
 * candidate personal data is ever returned.
 */
@RestController
@RequestMapping("/api/v1/platform/companies")
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class PlatformCompanyController {

    private final PlatformCompanyService companies;

    public PlatformCompanyController(PlatformCompanyService companies) {
        this.companies = companies;
    }

    @GetMapping
    public List<PlatformCompanyResponse> list() {
        return companies.list();
    }

    @PostMapping("/{tenantId}/suspend")
    public PlatformCompanyResponse suspend(@AuthenticationPrincipal UserPrincipal principal,
                                           @PathVariable UUID tenantId,
                                           @Valid @RequestBody CompanyActionRequest request) {
        return companies.suspend(tenantId, principal.id(), request.reason());
    }

    @PostMapping("/{tenantId}/reactivate")
    public PlatformCompanyResponse reactivate(@AuthenticationPrincipal UserPrincipal principal,
                                              @PathVariable UUID tenantId,
                                              @Valid @RequestBody CompanyActionRequest request) {
        return companies.reactivate(tenantId, principal.id(), request.reason());
    }

    @GetMapping("/{tenantId}/history")
    public List<CompanySuspensionLogResponse> history(@PathVariable UUID tenantId) {
        return companies.history(tenantId);
    }
}
