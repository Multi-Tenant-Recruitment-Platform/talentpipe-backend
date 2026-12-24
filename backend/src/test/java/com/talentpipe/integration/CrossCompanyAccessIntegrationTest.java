package com.talentpipe.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * One company's owner, holding every permission, calls each company endpoint
 * with another company's ids. Each must answer 404, as if the id did not
 * exist, and change nothing. New endpoints that take an id belong in the list.
 */
class CrossCompanyAccessIntegrationTest extends AbstractJobIntegrationTest {

    private record Call(HttpMethod method, String path, Object body) {
    }

    @Test
    void anOwner_reachesNothingOfAnotherCompany_byChangingIds() {
        Workspace acme = newWorkspace("Acme");
        Workspace globex = newWorkspace("Globex");
        Map<String, Object> vacancy = createPublished(acme.adminToken(), "Acme Secret Role");
        Object job = vacancy.get("id");
        UUID template = standardTemplate(acme);
        UUID recruiterRole = roleId(acme, "Recruiter");
        Member member = newMemberWithRole(acme, recruiterRole);
        Object application = applicationTo(job);

        String jobPath = "/api/v1/jobs/" + job;
        String applicationPath = "/api/v1/applications/" + application;
        String templatePath = "/api/v1/pipeline-templates/" + template;
        String rolePath = "/api/v1/roles/" + recruiterRole;
        Map<String, Object> newVacancy = completeVacancy("Taken Over");
        newVacancy.put("pipelineTemplateId", standardTemplate(globex));
        newVacancy.put("version", vacancy.get("version"));
        Map<String, Object> newRole = Map.of("name", "Taken Over", "permissions", List.of("team.view"));

        List<Call> calls = new ArrayList<>();
        for (String read : List.of("", "/hiring-team", "/stages", "/interview-panels", "/ideal-matching",
                "/screening-profile", "/applicants", "/applicants/summary", "/applications")) {
            calls.add(new Call(HttpMethod.GET, jobPath + read, null));
        }
        for (String move : List.of("/publish", "/close", "/archive", "/duplicate")) {
            calls.add(new Call(HttpMethod.POST, jobPath + move, null));
        }
        calls.add(new Call(HttpMethod.PUT, jobPath, newVacancy));
        calls.add(new Call(HttpMethod.PUT, jobPath + "/hiring-team", Map.of("memberIds", List.of())));
        calls.add(new Call(HttpMethod.PUT, jobPath + "/interview-panels", Map.of("panels", List.of())));
        calls.add(new Call(HttpMethod.PUT, jobPath + "/ideal-matching", Map.of("enabled", false)));
        calls.add(new Call(HttpMethod.PATCH, jobPath + "/features", Map.of("aiScreeningEnabled", false)));
        calls.add(new Call(HttpMethod.GET, applicationPath + "/review", null));
        calls.add(new Call(HttpMethod.GET, applicationPath + "/cv", null));
        calls.add(new Call(HttpMethod.POST, applicationPath + "/advance-to-interview", Map.of("version", 0)));
        calls.add(new Call(HttpMethod.POST, applicationPath + "/rescore", null));
        calls.add(new Call(HttpMethod.PATCH, applicationPath + "/status", Map.of("status", "REJECTED")));
        calls.add(new Call(HttpMethod.GET, templatePath, null));
        calls.add(new Call(HttpMethod.PUT, templatePath, templateBody("Taken Over", 80, 60, false, standardStages())));
        calls.add(new Call(HttpMethod.POST, templatePath + "/archive", null));
        calls.add(new Call(HttpMethod.POST, templatePath + "/duplicate", null));
        calls.add(new Call(HttpMethod.DELETE, templatePath, null));
        calls.add(new Call(HttpMethod.GET, rolePath, null));
        calls.add(new Call(HttpMethod.PUT, rolePath, newRole));
        calls.add(new Call(HttpMethod.POST, rolePath + "/duplicate", null));
        calls.add(new Call(HttpMethod.DELETE, rolePath, null));
        calls.add(new Call(HttpMethod.PUT, "/api/v1/team/members/" + member.id() + "/role",
                Map.of("roleId", roleId(globex, "Interviewer").toString())));
        calls.add(new Call(HttpMethod.POST, "/api/v1/team/invitations/" + member.id() + "/resend", null));
        calls.add(new Call(HttpMethod.DELETE, "/api/v1/team/invitations/" + member.id(), null));

        List<String> reached = new ArrayList<>();
        for (Call call : calls) {
            ResponseEntity<Map<String, Object>> answer =
                    call(call.method(), call.path(), globex.adminToken(), call.body());
            if (!answer.getStatusCode().equals(HttpStatus.NOT_FOUND)) {
                reached.add(call.method() + " " + call.path() + " -> " + answer.getStatusCode() + " " + answer.getBody());
            }
        }

        assertThat(reached).isEmpty();
        assertThat(call(HttpMethod.GET, jobPath, acme.adminToken(), null).getBody())
                .containsEntry("title", "Acme Secret Role").containsEntry("status", "PUBLISHED");
        assertThat(jdbc.queryForObject("SELECT status FROM applications WHERE id = ?::uuid", String.class, application))
                .isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject("SELECT name FROM pipeline_templates WHERE id = ?", String.class, template))
                .isNotEqualTo("Taken Over");
    }

    @Test
    void listsAndCounts_holdOnlyTheCallersCompany() {
        Workspace acme = newWorkspace("Acme");
        Workspace globex = newWorkspace("Globex");
        applicationTo(createPublished(acme.adminToken(), "Acme Secret Role").get("id"));
        newMemberWithRole(acme, roleId(acme, "Recruiter"));

        for (String path : List.of("/api/v1/jobs", "/api/v1/jobs/counts", "/api/v1/jobs/assignable-members?q=a",
                "/api/v1/roles", "/api/v1/roles/audit", "/api/v1/pipeline-templates", "/api/v1/tenant",
                "/api/v1/tenant/settings", "/api/v1/team", "/api/v1/applicants/vacancies",
                "/api/v1/applications/tenant")) {
            ResponseEntity<String> answer = rest.exchange(path, HttpMethod.GET,
                    new HttpEntity<>(bearer(globex.adminToken())), String.class);
            assertThat(answer.getStatusCode()).as(path).isEqualTo(HttpStatus.OK);
            assertThat(answer.getBody()).as(path)
                    .doesNotContain("Acme").doesNotContain(acme.tenantId().toString());
        }
        assertThat(callForList("/api/v1/team", globex.adminToken()).getBody()).hasSize(1);
        assertThat(callForList("/api/v1/applications/tenant", globex.adminToken()).getBody()).isEmpty();
    }

    /** Inserted directly: applying through the API is covered elsewhere, and only the ownership matters here. */
    private Object applicationTo(Object jobId) {
        UUID candidate = jdbc.queryForObject("""
                INSERT INTO candidates (full_name, identity_card_number, address, contact_number, email,
                                        password_hash, status)
                VALUES ('Acme Applicant', '200012345678', 'Colombo', '+94771234567', ?, 'x', 'ACTIVE')
                RETURNING id
                """, UUID.class, "applicant-" + UUID.randomUUID() + "@mail.test");
        return jdbc.queryForObject("""
                INSERT INTO applications (job_id, candidate_id, tenant_id, status)
                SELECT id, ?, tenant_id, 'APPLIED' FROM job_vacancies WHERE id = ?::uuid
                RETURNING id
                """, UUID.class, candidate, jobId).toString();
    }
}
