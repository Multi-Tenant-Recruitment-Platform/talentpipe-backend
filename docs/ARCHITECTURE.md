# TalentPipe Architecture

This document describes the finished TalentPipe system: the React SPA, the
Spring Boot modular-monolith API, the Python AI sidecar, the PostgreSQL
database and the AWS production topology. It is the reference for the
deployment guide ([DEPLOYMENT.md](DEPLOYMENT.md)), the API reference
([API.md](API.md)) and the operations runbook ([RUNBOOK.md](RUNBOOK.md)).

## 1. System context

TalentPipe is a multi-tenant recruitment platform. Companies register and
manage their own vacancies, pipelines, hiring teams and interview rounds;
candidates register globally, maintain one profile (including a private photo
and CV), apply to published vacancies and track their applications; platform
operators (`SUPER_ADMIN`) can list companies and suspend or reactivate one
with an audited reason.

```mermaid
flowchart LR
    candidate[Candidate<br/>browser] -->|HTTPS| edge
    recruiter[Company staff<br/>Owner / Recruiter /<br/>Interviewer / custom roles] -->|HTTPS| edge
    operator[Platform owner<br/>SUPER_ADMIN] -->|HTTPS| edge
    edge[AWS WAF + CloudFront<br/>one origin, HTTPS only] -->|/api/* via VPC origin| api
    edge -->|/media/* logos & covers| media
    edge -->|/* SPA assets| spa
    subgraph vpc[Private VPC - 2+ Availability Zones]
        api[Internal ALB] --> task[ECS Fargate task<br/>Spring Boot backend +<br/>Python AI sidecar on loopback]
        task --> db[(RDS PostgreSQL 15<br/>pgvector, Multi-AZ standby, encrypted)]
        task --> media[(S3 media bucket<br/>private, versioned)]
        task --> secrets[Secrets Manager<br/>DB, JWT, Resend, Gemini]
        task --> logs[CloudWatch logs + alarms] --> sns[SNS alarm email]
    end
    spa[(S3 SPA bucket<br/>private, versioned)]
    registry[ECR<br/>backend + AI sidecar images] -.->|deploy| task
    gh[GitHub Actions<br/>OIDC, staging gate, production approval] -.->|roll out| task
```

- **One public origin**: the SPA calls relative `/api/v1`. CloudFront routes
  `/api/*` to an internal load balancer through a VPC origin, `/media/*` only
  to public company logos/covers, and everything else to the SPA bucket
  (history fallback via a CloudFront function).
- **Private network**: ECS tasks and RDS have no public IPs; database subnets
  have no outbound route. Security groups only allow CloudFront → ALB → tasks →
  database.
- **Private candidate files**: candidate photos and CVs live under private S3
  keys and are streamed by authenticated API endpoints (`/candidates/me/photo`,
  `/applications/{applicationId}/cv`, `/applications/{applicationId}/photo`).
  CloudFront's media function and the bucket policy return 404 for those keys.

## 2. Application modules

The backend is a modular monolith under `com.talentpipe`:

| Module | Responsibilities |
|---|---|
| `auth` | Registration, login/workspace selection, refresh-token rotation in an HttpOnly cookie, email verification, password reset, invitations, company-defined roles and permissions, team management |
| `tenant` | Tenant profile/settings, logo/cover media, public company profile, platform-company controls (`SUPER_ADMIN`) |
| `candidate` | Candidate self-registration, profile, private photo/CV storage, Talent Pool membership and audit |
| `job` | Job vacancies, pipeline snapshots, hiring team, interview panels, ideal-candidate matching profile, vacancy scorecards, public job board and search |
| `pipeline` | Reusable pipeline templates with stages, benchmarks and default thresholds |
| `application` | Applications, stage history, screening state, recruiter review panel, pipeline board, bulk moves, withdrawals and interviews APIs (`interview` package) |
| `interview` (Sprint 9) | Interview scheduling/reschedule/cancel, panel members from the vacancy's configured stage panels, feedback scorecards, benchmark outcome and interview history |
| `matching` | pgvector similarity queries between CV and job embeddings |
| `ai` | HTTP client for the AI sidecar (CV text extraction, embeddings) |
| `notification` | Transactional email (Resend transport or console mode), templates, rejection and status notifications |
| `security` | Stateless JWT access tokens, request filters, tenant resolution, permission resolution, CSP/security headers, login rate limiting |
| `common` | Shared exception/error model, storage abstraction (local/S3), validation, sanitizers, paging |

Cross-module calls go through services/DTOs, not another module's entities.
Tenant isolation is enforced both in the ORM (`TenantContext`-scoped queries and
RLS migrations) and by taking the tenant from the access token, never from a
request body.

### Main request flows

1. **Sign-in / session**: `POST /auth/login` (optional `X-Tenant-Subdomain`,
   or multi-workspace selection) returns a short-lived access token in JSON and
   sets the rotating refresh token only as an `HttpOnly; Secure;
   SameSite=Strict` cookie scoped to `/api/v1/auth`. `POST /auth/refresh`
   rotates the cookie single-flight; `POST /auth/logout` revokes and clears it.
   The SPA keeps the access token in memory and requests the user's permissions
   from `/auth/me`; the backend resolves company permissions from the current
   role on every request (with a short cache), so role edits apply immediately.
2. **Candidate application**: candidate uploads/updates profile and CV →
   public job board lists `PUBLISHED` vacancies of active companies →
   candidate applies via `POST /public/jobs/{jobId}/applications` (optional
   resume part) → backend stores the application/CV, runs AI extraction and
   embeddings asynchronously in the sidecar → recruiter reviews, advances,
   rejects or moves the applicant on the pipeline board → status/stage history
   and candidate notifications/emails are recorded.
3. **Interview**: recruiter schedules/reschedules/cancels an interview with a
   UTC instant + IANA time zone and panel from the round's configured
   interviewers → overlapping active interviews are refused (409) → panel
   members submit category scores/notes and a recommendation → scores are
   averaged to 0–100 against the stage benchmark; below benchmark records an
   interview result and notifies the candidate, at/above waits for the
   recruiter.
4. **Blind mode**: when effective on a vacancy/company, reviewer endpoints mask
   name/contact/photo and CV file name + text until the applicant reaches the
   Onboard stage; the original CV/photo download is refused with 422.
5. **AI sidecar**: the FastAPI service in `ai-service/` extracts CV text and
   produces Gemini embeddings. The backend talks to it over loopback inside the
   same ECS task (`http://127.0.0.1:8000`); both share the task's memory and
   secrets are injected from Secrets Manager. It never exposes a public port.

## 3. Data and storage

- **PostgreSQL 15** with `pgvector` and `uuid-ossp`; Flyway owns the schema
  (`backend/src/main/resources/db/migration`, versioned migrations only, no
  automatic repair in production). Core tables include tenants/users/roles,
  invitations, candidates/CVs, job vacancies/stages/panels, applications and
  stage events, pipeline templates, embeddings, notifications and interviews.
- **File storage**: `FileStorageService` selects local disk (dev/CI) or S3
  (`STORAGE_PROVIDER=s3`). Company logos/covers are public via CloudFront
  `/media/*`; candidate photos/CVs are private keys read only via authenticated
  API endpoints. Uploads are content-validated (magic bytes, size limits).
- **Email**: Resend transport when `RESEND_API_KEY` is set; console mode only
  in local development. Live environments (`prod`/`staging` profile or
  `REQUIRE_EMAIL_KEY=true`) refuse to start without the key.

## 4. Production topology (AWS)

| Layer | Resources |
|---|---|
| Edge | Route 53 optional alias records, ACM certificate in `us-east-1`, AWS WAF (managed rules + per-IP rate limit), CloudFront with SPA/media/API behaviors, custom security headers/CSP policy, viewer-IP function and SPA/media router functions |
| Network | VPC across 2 AZs, public subnets with a NAT gateway, private app/data subnets, S3 gateway endpoint, flow logs, private security groups |
| Compute | ECS Fargate cluster/service with backend + AI sidecar containers per task, rolling deployment with circuit breaker rollback, CPU/memory autoscaling, internal ALB with readiness checks on `/actuator/health/readiness` |
| Data | RDS PostgreSQL 15 encrypted, TLS-only, automated backups, deletion protection, Multi-AZ standby in production, final snapshot on delete |
| Storage/secrets | Private versioned SPA and media S3 buckets (CloudFront OAC), Secrets Manager for DB password, JWT key, Resend key and Gemini key; ECR repositories for backend and AI images |
| Operations | CloudWatch logs (backend, AI sidecar, PostgreSQL slow queries, VPC rejected flows), metric alarms to SNS email, health probes `/actuator/health/liveness` and `/readiness` |

Staging is the same Terraform root with `environment = "staging"`, its own
state key, resources, database, buckets, OIDC roles and GitHub `staging`
environment. Both stacks can share one AWS account.

## 5. Delivery pipeline

1. Pull requests run backend Maven tests (unit + Testcontainers integration),
   Python lint/tests, Terraform format/validate/test against a mocked provider,
   CloudFront function tests, Trivy/hadolint scans and the frontend build/tests
   in their respective repositories.
2. A release to `master` starts the production deploy workflow. It first calls
   the reusable staging workflow for the exact commit (tests, builds, rolls out
   to staging and smoke-tests staging). Only if staging succeeds does the
   production job become eligible, and it then waits for required-reviewer
   approval on the GitHub `production` environment.
3. Deploys are rolling with automatic ECS rollback; images are immutable and
   tagged by commit SHA, so rolling back is re-running the workflow for the
   previous commit (which also passes through staging first).

See [DEPLOYMENT.md](DEPLOYMENT.md) for setup and [RUNBOOK.md](RUNBOOK.md) for
day-2 operations, alerts, restore drills and cost.
