# TalentPipe — Architecture Decision Records

Short, dated records of decisions that shape the codebase. Newest last.

---

## ADR-1 — Tenant resolution at login via `X-Tenant-Subdomain` header (Week 1)

**Date:** 2026-07-14 · **Status:** Accepted (transitional)

### Context

Users are unique per `(tenant_id, email)`, not globally — the same email can
hold accounts in two different companies. Login therefore MUST know which
tenant it is authenticating against before it can even look the user up.

In production the tenant is identified by the subdomain the browser is on
(`acme.talentpipe.io` → tenant `acme`), derived server-side from the **Host
header**. Local development has no real subdomains on `localhost`, and
Week 1 has no ingress/DNS setup.

### Decision

For Week 1, `POST /api/v1/auth/login` resolves the tenant from an explicit
**`X-Tenant-Subdomain` request header**. The login body stays exactly
`{ email, password }`; the SPA's login form collects the subdomain and sends
it as that header.

Two principles preserved by this choice:

1. **Tenant identity never travels in a request body or path parameter** — a
   header is transport context, swapped later for the Host header without any
   change to the body contract.
2. The login failure for a wrong subdomain, unknown email or wrong password is
   the same generic `401` — account existence never leaks across tenants.

### Production follow-up

Replace the header source with Host-header parsing at the edge (keeping the
header as a dev/testing override), once real subdomains exist. The seam is a
single line in `AuthController`.

---

## ADR-2 — Account-lockout columns now, lockout logic in Week 2 *(resolved)*

**Date:** 2026-07-14 · **Status:** Accepted

### Context

Brute-force protection (failed-attempt counting + temporary lockout) is
scheduled for Week 2, but the `users` table ships in Week 1's
`V2__auth_tables.sql`.

### Decision

`users.failed_login_count` (SMALLINT NOT NULL DEFAULT 0) and
`users.locked_until` (TIMESTAMPTZ NULL) are created **now**, unused. This
avoids an `ALTER TABLE` migration one week after the table's birth and keeps
the Week 2 change purely behavioral (service-layer logic + tests).

**Resolved in Week 2:** the logic now lives in `AuthService.authenticateUser`
and `CandidateAuthService.authenticate`, with the policy constants shared in
`common/util/LockoutPolicy` (5 attempts → 15 minutes). `V7` added the same two
columns to `candidates`, since candidates authenticate through a separate path
and needed identical protection.

The lock is checked **before** the password comparison: a locked account stays
locked even for the correct password, otherwise the lock means nothing.

---

## ADR-3 — Candidates are a separate identity, not users with a role

**Date:** 2026-07-20 · **Status:** Accepted

### Context

Both company staff and candidates authenticate, and it is tempting to make
`CANDIDATE` just another row in `users`. The two are structurally different:
company users are unique per `(tenant_id, email)` and always belong to a tenant;
candidates are tenant-independent with a globally unique email, and a single
candidate applies to many companies.

### Decision

Candidates live in their own `candidates` table with a globally unique email,
and their tokens carry `role=CANDIDATE` and **no** `tenant_id` claim. Login
distinguishes the two by the presence of the `X-Tenant-Subdomain` header:
present ⇒ company user, absent ⇒ candidate (then SUPER_ADMIN).

Module boundaries follow the same split. The candidate module owns every
candidate password comparison and exposes only `CandidateProfile` through
`CandidateAuthService`; the auth module never sees a `Candidate` entity or its
hash. Before Week 2 the auth services imported candidate repositories directly —
that coupling is now removed.

### Consequence

An email can legitimately identify a candidate account *and* company accounts in
several tenants at once. Forgot-password therefore issues one token per matching
account rather than guessing which was meant.

---

## ADR-4 — Shared token tables across both identities

**Date:** 2026-07-20 · **Status:** Accepted (with a known trade-off)

### Context

A teammate's `V6` migration dropped the foreign keys on `refresh_tokens`,
`password_reset_tokens` and `email_verification_tokens` so candidate ids could be
stored in them, since candidates are not `users` rows.

### Decision

Keep it. Re-normalizing into per-identity token tables is a schema change to
already-applied migration history, and the sprint has better uses for that time.
The `owner id` in those tables is resolved against `users` first, then
`candidates`.

Candidate email verification is the exception — it has its own
`candidate_verification_tokens` table with a real FK, because it was created that
way and the FK is worth keeping.

### Trade-off

Weaker referential integrity: an orphaned token row is possible if an account is
deleted. Accepted for now because tokens are single-use and short-lived; revisit
when candidate volume justifies it.

---

## ADR-5 — Notifications are tenant-scoped; candidate email is not recorded

**Date:** 2026-07-20 · **Status:** Accepted

### Context

The design doc specifies a `notifications` table that is tenant-scoped and
references `users(id)`. Candidates have neither a tenant nor a `users` row.

### Decision

`notifications` records outbound email for **company users only** (verification,
password reset, invitation) with a `PENDING → SENT | FAILED` lifecycle. Candidate
email is delivered through exactly the same async path but is **not** persisted:
forcing it into the table would mean either a nullable `tenant_id` (destroying
the scoping that makes the table safe to query per tenant) or a fake tenant.

SUPER_ADMIN mail is unrecorded for the same reason — no tenant.

### Consequence

Candidate delivery failures are visible in logs (with a correlation id) but not
queryable per tenant. A `candidate_notifications` table is the obvious follow-up
if candidate email needs an audit trail; deliberately deferred rather than
bolted on.

---

## ADR-6 — Email is event-driven and never fails the request

**Date:** 2026-07-20 · **Status:** Accepted

### Context

The first Resend integration called the mail API from the request thread via a
raw `new Thread()` per email, with no timeouts, no failure record and no pool.

### Decision

Business services never call a transport. They publish a
`NotificationRequestedEvent`; `NotificationDispatcher` consumes it with
`@TransactionalEventListener` (AFTER_COMMIT) + `@Async` on a bounded pool.

Two properties come from that pairing:

1. **After commit** — no email is ever sent for a transaction that rolled back,
   and the token the link points at is guaranteed to exist when it arrives.
2. **Async** — Resend latency never becomes API latency, and a mail outage marks
   the attempt FAILED instead of 500-ing registration, reset or invitation.

The transport is chosen at startup by whether `RESEND_API_KEY` is set: real
sending when it is, console logging when it is not. There is deliberately **no
default API key** — the previous default was a live key committed to the repo.

### Note

Links (which carry live single-use tokens) are logged **only** in console mode,
where nothing is being delivered. The Resend path logs recipient and subject only.

---

## ADR-7 — The vacancy lifecycle is enforced by the entity, not by its callers

**Date:** 2026-10-03 · **Status:** Accepted

### Context

A vacancy moves `DRAFT → PUBLISHED → CLOSED → ARCHIVED` (PB-018 → PB-022). Three
rules must hold however the vacancy is reached: status follows only those
arrows; a published vacancy is always complete; a closed or archived one is
never edited. Checked in each service method, every new method is a new chance
to forget one.

### Decision

- `VacancyStatus` owns the transition table; `JobVacancy` has no setters and
  changes only through `applyContent`, `publish`, `close` and `archive`, each of
  which refuses an illegal move with a `422`. The service orchestrates and
  scopes by tenant; it cannot bypass the rules.
- "Create as published" is a draft published in the same transaction — there is
  one route into `PUBLISHED`, so one place completeness is checked.
- Status changes are their own endpoints, never a field on `PUT`. `PUT` carries
  the `version` it was based on (`@Version`); a stale one is `409`.
- Nothing deletes a vacancy. Archiving is a status, which is what keeps the row
  — and its `publishedAt` / `closedAt` / `archivedAt` — available to reporting.
- CHECK constraints in `V12` restate the invariants (legal statuses, and which
  timestamps a status implies), so a row written outside the application cannot
  hold a state the state machine could never produce.
- The machine is one-way because the backlog defines no reopen or unarchive.
  Adding one is a change to the table in `VacancyStatus` (and the frontend's
  `VACANCY_TRANSITIONS`).

### "Closed vacancies stop accepting applications"

The applications module must not read a vacancy's status. It calls
`VacancyApplicationGate.requireOpen(vacancyId)` inside its submitting
transaction. The gate takes a shared row lock (`SELECT … FOR SHARE`), so a
concurrent close waits for in-flight applications and every later application
sees `CLOSED` — there is no window in which an application lands just after a
close. Applicants do not block each other. A deadline that has passed refuses
applications too, without changing the status: auto-closing at the deadline is
a product decision still open.

### Deadlines are judged in the tenant's timezone

A deadline is a calendar day. "Today" is taken in the timezone on the company
profile (UTC if unset), so a Colombo company's vacancy is publishable, and
open, until midnight in Colombo rather than in UTC.

---

## ADR-8 — Public job search runs on PostgreSQL full-text search

**Date:** 2026-10-03 · **Status:** Accepted

### Context

Candidates search published vacancies by keyword and filter by category and
location (PB-017). The data already lives in PostgreSQL; the volume is thousands
of live adverts, not millions.

### Decision

No separate search engine. A second system would have to be kept in step with
the first, and "edits are reflected immediately" would become "eventually".

- **Keyword**: a `tsvector` column that PostgreSQL **generates** from the advert
  (title A, skills and department B, summary and location C, description D),
  queried with `websearch_to_tsquery` and ranked with `ts_rank`. Being generated,
  it is rewritten in the same transaction as the row — there is nothing to
  reindex and no way for it to drift.
- **Category** is the vacancy's `department`, matched whole and case-insensitively.
  **Location** is a case-insensitive "contains", served by a trigram index.
- **Indexes** are partial on `status = 'PUBLISHED'`: they hold only live adverts,
  so drafts and the growing archive cost searches nothing.
- **The SQL is assembled per request** from fixed fragments, containing only the
  filters in use (`PublicJobSearchQuery`). The one-statement alternative
  (`:x IS NULL OR …`) hides the active filters from the planner. Every
  user-supplied value is a bound parameter.
- **GIN indexes use `fastupdate = off`.** With the default, new entries wait in a
  pending list until vacuum and the planner avoided the index entirely on a
  freshly loaded table. Publishes are rare and searches are constant.
- **Nothing is cached**, so a publish, edit or close is visible on the next request.
- **Public URLs** use `title-company-<id as 32 hex>`; only the id is looked up.
  Unique by construction, stable when a title is edited, nothing to store.
- The job module does not join `tenants`. Company names and logos for a page of
  results come from `TenantService.findCompanySummaries` in one call.

`PublicJobSearchIntegrationTest` runs `EXPLAIN` on the production statements and
fails if any stops using its index.

### Known limits

- The text-search configuration is `english`: stemming and stop words are
  English-only, and a query made only of stop words (including "IT") matches
  nothing — the category filter covers that case.
- `C++`, `C#` and `C` all index as `c`. `Node.js` and `CI/CD` are indexed both
  whole and split, so `node` and `ci` find them.
- Paging is by offset. Fine at this scale; switch to keyset on
  `(published_at, id)` if deep paging ever matters.
- If the function behind the generated column changes, existing rows keep their
  old vector until rewritten (`UPDATE job_vacancies SET title = title`).
- Vacancies of suspended tenants are not yet filtered from the board; nothing
  can suspend a tenant today (`TODO(sprint3)` in `PublicJobService`).

---

## ADR-9 — Company-defined roles built from a permission catalogue

**Date:** 2026-10-23 · **Status:** Accepted

### Context

Companies do not all hire with an "HR manager" and an "interviewer". One wants
a coordinator who runs the team and the interview schedule; another wants a
panel member who only conducts interviews. Fixed roles cannot express that, and
checks such as `hasRole('HR_MANAGER')` tie every endpoint to one company's
org chart.

### Decision

- **Permissions are code, roles are data.** `Permission` is the catalogue — a
  stable key, a group, a label and a description each, plus what it needs
  (`team.invite` needs `team.view`). A company composes roles from it
  (`tenant_roles`, `tenant_role_permissions`, V16). Endpoints check permissions
  (`@RequirePermission`, `@RequireCompanyMember`), never role names.
- **Three default roles** per workspace: Owner (every permission, always; not
  editable), Recruiter and Interviewer (editable, not deletable).
- **Resolved per request.** The token says who you are, not what you may do.
  `RolePermissionResolver` loads the member's current permissions, cached per
  user for at most a minute and evicted when a role or member changes. A change
  takes effect on the next request, with no re-login and no stale token.
- **Guardrails:** nobody grants or revokes a permission they do not hold; only
  an Owner makes or moves an Owner; the last active Owner cannot be moved; a
  role in use is deleted only by reassigning its members; role edits use
  optimistic locking; every change is audited (`tenant_role_audit_events`).
- **The database keeps a role in its tenant**: a member's role is a composite
  foreign key `(tenant_role_id, tenant_id)`.
- **Transition:** `users.role_id` stays as a nullable mirror of the default
  roles, and their members also carry the old `ROLE_COMPANY_ADMIN` /
  `ROLE_HR_MANAGER` / `ROLE_INTERVIEWER` authorities, so branches written
  against fixed roles keep working. A custom role gets neither, so an old
  check fails closed. Responses keep `role` (`CUSTOM` for a custom role) next to
  the new `roleId`, `roleName` and `permissions`. Remove both in sprint 3
  (`TODO(sprint3)` in `Authorities`).
- `EndpointAuthorizationDriftTest` fails the build if an endpoint outside
  `/auth` and `/public` has no authorization annotation, or if a company
  endpoint checks one of the old role names.
- **Why the old names are banned on endpoints (2026-11-27).** Pipeline
  templates and the applicant list/status change were still on
  `hasAnyRole(...)` after the merge. The old authorities follow the default
  role, not its permissions, so every Interviewer could list and reject every
  applicant in the company, a Recruiter kept both after an Owner took the
  permissions off the role, and a custom role given `applications.manage` or
  `pipeline.templates.manage` got `403`. Both now check permissions, and the
  drift test keeps it that way. The `ROLE_*` authorities themselves still go
  in sprint 3.

### Moving a branch from roles to permissions

| Old check | Use instead |
| --- | --- |
| `hasRole('COMPANY_ADMIN')` on team endpoints | `team.view` / `team.invite` / `team.manage` |
| `hasRole('COMPANY_ADMIN')` on company profile, logo, cover | `settings.edit` |
| `hasAnyRole('COMPANY_ADMIN','HR_MANAGER')` reading vacancies | `@RequireCompanyMember`, scoped in the service (ADR-11) |
| `hasAnyRole('COMPANY_ADMIN','HR_MANAGER')` writing vacancies | `jobs.manage`; publish / close / archive `jobs.publish` |
| pipeline templates (`Pipeline-Template-Creation`) | `pipeline.templates.manage` |
| listing applications (`Job-Application-Submission-&-Tracking`) | `applications.view.all`, or scope to vacancies the member works on |
| moving / rejecting applications | `applications.manage` |
| scheduling interviews | `interviews.schedule`; conducting them `interviews.conduct` |
| notifications sent "to HR managers" | the members holding the permission the event concerns |
| member roles in `Manage-Recruitment-Teams` | `PUT /team/members/{id}/role` with a `roleId` |

A new permission is a new constant in `Permission`; give it to the default roles
that should have it in `SystemRole`, and write a migration if existing Recruiter
or Interviewer rows should gain it.

---

## ADR-10 — Choosing a workspace at sign-in

**Date:** 2026-10-23 · **Status:** Accepted

### Context

The sign-in modal sends only an email and a password; it has no subdomain to
send (ADR-1). Users are unique per `(tenant, email)` and candidates are a
separate identity (ADR-3), so one email can fit several accounts. The old
header-less login signed in to the first company account whose password
matched, in no defined order, and a person whose company and candidate
accounts shared a password could never reach the candidate one.

### Decision

- Without `X-Tenant-Subdomain`, the password is checked against **every**
  account using the email: memberships of any company, a platform
  administrator, the candidate account.
- One match signs in as before. Several answer `409 WORKSPACE_SELECTION_REQUIRED`
  with the choices and a token; `POST /auth/login/select` exchanges the token for
  the chosen account. We did not forbid one email in two companies: consultants
  and people who change jobs exist, and a choice costs one screen.
- **The token** is 32 random bytes, stored as its SHA-256 only
  (`login_selections`, V17), valid for two minutes, single-use (row-locked when
  redeemed), and bound to the accounts the password was checked against — the
  second step never takes a password and never accepts another account. A choice
  refused because the account is unverified or locked does not use it up.
- **Locked accounts are never password-checked on this path.** Otherwise a
  password that fits a locked account would answer differently from one that
  does not, and the lock could be guessed around. A failed attempt counts
  against every account that was checked, since one guess tests them all.
- Disabled accounts are left out entirely.
- Listing the choices leaks nothing: the caller has proven the password for each.

### Consequence

The frontend needs one more step after sign-in (pick a workspace) and must
branch on `code`, not on the message.

---

## ADR-11 — A vacancy is visible to the people who work on it

**Date:** 2026-10-23 · **Status:** Accepted

### Context

With custom roles (ADR-9), "can see vacancies" stopped being all or nothing. An
interviewer needs the vacancies they interview for and no others; a junior
recruiter may run their own adverts without seeing the rest.

### Decision

- `jobs.view.all` sees every vacancy in the company. Without it, a member sees
  the vacancies they **work on**: created (`created_by`, V18), recruit for,
  manage, or are on the hiring team of (`job_vacancy_team_members`, V18).
- Everything else is `404`, for reads and writes — the same rule as across
  tenants, applied inside one. Writes need their permission as well.
- The rule is written once for single lookups (`JobVacancyRepository.WORKS_ON`)
  and once for the list (`VacancySpecifications.worksOn`); `VacancyAccess` is the
  only way recruiter-side code loads one vacancy.
- The controller builds a `VacancyViewer` (tenant, user, sees-all) from the
  token and the current permissions, so services never read security state.
- The hiring team decides visibility only. Members must be active and in the
  vacancy's company; composite foreign keys enforce the company in the database.

Applications should follow the same rule with `applications.view.all`.

---

## ADR-12 — Industries come from a fixed list

**Date:** 2026-10-23 · **Status:** Accepted

### Context

A vacancy should be filed under an industry its company works in, which needs
both to be comparable. The company's industry was free text.

### Decision

- `ProfileTaxonomy.INDUSTRIES` — the list the frontend's forms already show —
  is the only accepted set, stored as those labels and matched loosely
  (`OptionKey`). A company has a main industry and up to three more.
- A vacancy's industry must be one of its company's (`VacancyIndustryPolicy`).
  It defaults to the main one and is kept if the company later drops it, so an
  unrelated edit never fails.
- It is **not required to publish**: requiring it would block every company that
  has not filled in its profile, including through today's frontend.
- V19 rewrote existing free-text values to the list; anything unmatched became
  `Other`. Only API clients could have stored such values — the forms only ever
  offered the list.

---

## ADR-13 — Feature switches are stored, not just shown

**Date:** 2026-10-23 · **Status:** Accepted

The vacancy switches (AI screening, candidate matching — PB-015) and the company
ones (blind screening, and the defaults a new vacancy starts with) are columns
(V20), changed through endpoints where a switch left out keeps its value. A
company default applies only to vacancies created afterwards. Nothing acts on
them yet: the screening, matching and review modules read them when they land.

---

## ADR-14 — Tenant isolation enforced in the ORM, not just by discipline

**Date:** 2026-08-09 · **Status:** Accepted · **Updated:** 2026-10-27, on
merging into `development` (more entities, cross-company endpoints)

### Context

The isolation story requires that *all* queries are scoped by tenant id and
that cross-tenant access is denied. Until now that held only by discipline:
every service had to remember the `tenant_id` predicate (or an ownership
`.filter(...)`) by hand. One forgotten `findById` in a future module would
silently serve another company's data — the worst failure mode this platform
has.

### Decision

Three independent layers, each sufficient to stop a cross-tenant read:

1. **Context** (existing): `TenantContext` is populated only from the verified
   JWT and cleared in a `finally` block (leak-guard tested).
2. **ORM filter** (new): a Hibernate `@FilterDef`/`@Filter`
   (`tenant_id = :tenantId`, `applyToLoadByKey = true`) on the tenant-scoped
   entities: `User`, `Notification`, `TenantRole`, `RoleAuditEvent`,
   `JobVacancy` and `VacancyTeamMember`. `TenantFilterAspect` enables it on
   the transaction's session for any repository call made while a tenant is in
   context, so the predicate is appended at the SQL level to every query —
   including loads by primary key. A cross-tenant row is not "forbidden", it is
   *invisible*: lookups come back empty and surface as **404**, never
   confirming existence (standing convention).
3. **Service checks** (existing): explicit tenant-scope re-checks (e.g. in
   `InvitationService`) remain as an independent layer.

The filter is deliberately NOT enabled when no tenant is in context:
unauthenticated flows (login, register, emailed-link endpoints), candidates and
SUPER_ADMIN legitimately query across tenants (global login's find-by-email,
global password reset), and the async email threads carry no context at all.

Nor is a tenant bound on `/api/v1/auth/**` or `/api/v1/public/**`, even when
the request carries a valid company token (`TenantResolvingFilter`). Those
endpoints span companies by design, and the browser sends whatever token it
holds: signing in to a second workspace must find the account in *that*
company, an emailed link belongs to whoever received it, and the public board
lists every company's adverts. Binding the token's tenant there would hide the
very row the request is about (found while merging: a signed-in member of
company A got 401 signing in to company B).

### Consequences

- New tenant-scoped entities must add one `@Filter` line and their table gets
  isolation for free — the default becomes *scoped*, not *global*.
- `@Filter` does not apply to native SQL. The two native queries today (public
  job search and the board's salary ranges) serve only the public board, which
  never runs with a tenant; any native query added for company data must scope
  by hand and say so in review.
- The filter is enabled on the transaction's session, so it covers repository
  calls made inside a transaction — every company read path. The one
  tenant-scoped read outside one, the per-request permission lookup in
  `RolePermissionResolver`, compares the user's company with the token's
  itself. The session ends at commit, so pooled threads and connections cannot
  carry a stale tenant into the next request.
- Applications, the older `jobs` table and pipeline templates are scoped by
  their own services today and can opt in with the same one line once their
  owners have checked their flows.
- Guarded by `TenantIsolationIntegrationTest`, including tests that bypass
  the service layer entirely to prove the ORM layer alone blocks cross-tenant
  reads on every filtered table (`findAll` narrowed, foreign `findById` empty,
  unscoped again once the context is cleared), and tests that sign in to a
  second company and open another company's advert while holding a token.

---

## ADR-16 — Production runs on AWS behind one CloudFront distribution

**Date:** 2026-11-26 · **Status:** Accepted

### Context

So far the platform has only run on our own machines. Production needs HTTPS
for the SPA, the API and uploaded images, a managed PostgreSQL with pgvector,
somewhere safe for secrets, and deploys that don't need anyone on a server and
don't take the site down.

### Decision

Everything runs on AWS. It's written in Terraform (`infra/terraform`) and
deployed from GitHub Actions. Details are in [DEPLOYMENT.md](DEPLOYMENT.md).

- One CloudFront distribution sits in front of everything. `/api/*` goes to
  the backend, `/media/*` to the media bucket and the rest to the SPA bucket.
  The browser sees one origin, same as with nginx locally, so the frontend
  keeps calling `/api/v1`.
- The backend has no public address. The load balancer is internal and
  CloudFront reaches it through a VPC origin. The tasks and the database are
  in private subnets, and the database subnets can't reach the internet.
- The backend runs on ECS Fargate with the same image `docker compose` builds.
  Deploys are rolling: a new task only gets traffic once its readiness check
  passes (database included), and ECS rolls back if the new tasks never get
  healthy.
- RDS PostgreSQL 15, the version we use everywhere else. Encrypted, TLS only,
  automated backups and deletion protection.
- Secrets stay out of the code, CI and the Terraform state. Terraform
  generates the database password and the JWT key with ephemeral values and
  write-only arguments, and ECS passes them to the tasks from Secrets Manager.
  The Resend key is added by hand.
- GitHub deploys through OIDC, so there are no AWS keys in GitHub. Each repo
  can only assume its own role, and only from its `production` environment.
- The client IP comes from CloudFront. Behind the load balancer the socket
  address isn't the visitor's, and anyone can send an `X-Forwarded-For`. A
  CloudFront function sets `X-Viewer-Ip` instead, and the backend only trusts
  that header on requests from inside the VPC (`FORWARD_HEADERS_STRATEGY=native`,
  `CLIENT_IP_HEADER`).

### Consequences

- About US$110–140 a month at low traffic, mostly the NAT gateway, the load
  balancer and the two tasks that are always running.
- Media URLs look like `<site>/media/<key>` (`AWS_CDN_BASE_URL`). Only logos,
  covers and photos can be fetched that way. CVs only go through the API.
- SPA routes are rewritten to `index.html` by a CloudFront function. CloudFront
  error pages would do the same, but they'd also replace the API's real 403
  and 404 responses.
- The deploy workflow decides which image the service runs, not Terraform. A
  Terraform change to the backend's settings reaches the tasks on the next
  deploy.
- Flyway still migrates on startup while the old tasks are serving, so a
  migration has to keep working with the previous release.
- New endpoints: `/actuator/health/liveness` and `/readiness`. They don't need
  a token, and they're only reachable inside the VPC since CloudFront only
  forwards `/api/*`.
- The Terraform has offline tests against a mocked provider. They check the
  security rules we care about: no public database, no public CVs, no caching
  of the API, no secrets in plain environment variables.

---

## ADR-17 — What screening and blind mode mean for the candidate

**Date:** 2026-12-24 · **Status:** Accepted

### Context

The recruiter's side of an application (`review_status`) and the candidate's
side (`status`) could disagree. A candidate the AI rejected still read
"Applied" and was never told. Blind mode hid the name but still served the
original CV.

### Decision

- A decision sets both sides, and a rejection emails the candidate (BR-3)
  through `RejectionNotifier`. A recruiter can take a rejection back.
- The match score decides nothing by itself. Since 2026-12-27 it is the live
  similarity of the CV's and the vacancy's embeddings (V34), which replaced the
  LLM's score (V35). New applications stay `PENDING_SCREENING` until a recruiter
  acts; advancing and rejecting by score wait until the thresholds are tuned.
- Shortlisting by status moves an applicant to the first interview round, so
  it needs that round's scorecard (`422 SCORECARD_REQUIRED`), like every other
  move into an interview.
- Blind mode is on when the vacancy **or** the company switches it on, and
  hides identity until Onboard (BR-9), not until shortlisting. The original CV
  is refused; reviewers read its text with name, contact details and
  university masked. `JobScreeningFacade.effectiveBlindMode` decides whether
  blind mode is on, and `BlindMode.hidesIdentity` whether it still hides an
  applicant at their current stage.

### Consequences

- Masking finds patterns: it can miss a nickname, an unusual school or a
  postal address.
- Rejection emails follow ADR-5: they are sent, but not stored as
  notifications.
- Applicants the AI rejected before this change are not emailed and keep the
  status they had.
- An embedding lost to a restart is not retried by itself; start once with
  `AI_EMBEDDING_BACKFILL=true` to fill the gaps. That backfill also reads the
  CVs still `PENDING` because the AI service was down when they were uploaded.

---

## ADR-18 — What the Overview page counts

**Date:** 2026-12-28 · **Status:** Accepted

### Context

The Overview page showed sample figures. Real ones need fixed definitions, or
two numbers on the same page can disagree.

### Decision

- One read-only endpoint, `GET /overview`, in the `analytics` module. It owns no
  tables and reuses the applicant list's visibility (ADR-11), blind-mode rule
  (ADR-17) and score.
- Applicant figures cover published vacancies. Stage names differ per vacancy,
  so applicants are grouped by the four kinds of stage, and those counts add up
  to the active applicants.
- Job figures follow `jobs.view.all` and applicant figures
  `applications.view.all`, because a role can hold one without the other.
- No conversion rate, time to hire or offer acceptance: offers and hire dates
  are not recorded, so any such figure would be a guess.
- "Upcoming interviews" lists who is in an interview round and how long they
  have waited. TalentPipe does not store interview dates yet.

### Consequences

- Once interviews can be scheduled, that list should show dates and sort by them.
- Figures are read live on every request. If a company grows large enough for
  that to be slow, index `application_stage_events (tenant_id, created_at)` first.

---

## ADR-19 — In-app notifications

**Date:** 2026-12-28 · **Status:** Accepted

### Context

The dashboard needs a bell that says what wants attention. Several modules
cause notifications, two servers or more run in production, and blind hiring
can be switched on after a notification was saved.

### Decision

- A new table, `in_app_notifications`. `notifications` stays what it is: the
  delivery log of staff emails (ADR-5).
- **Ids, not text.** A row holds the type and what it is about. Names, titles
  and times are read with the list, under the blind-mode rule and the vacancy
  visibility (ADR-11) of that moment.
- **Same transaction.** `InAppNotificationListener` listens synchronously to
  what modules announce, so a notification exists exactly when its change does.
- **One source for status changes.** `Application` raises
  `CandidateStatusChangedEvent` in its only status setter, published when it is
  saved. A new feature that changes the status cannot forget to announce it.
- **Owed feedback is looked for every minute**, because nothing happens in the
  system when an interview ends. Interviews are locked with `SKIP LOCKED` and a
  unique index allows one request per person per interview, so every server may
  run it.
- **Clients poll** the unread count. Pushing would need sticky connections or a
  broker between servers, for news that can wait half a minute.

### Consequences

- An application must be changed through its repository's `save`: a bulk
  `UPDATE` of `applications.status` announces nothing.
- Nothing deletes old notifications yet. The unread count has its own index, so
  this costs storage only.

---

## Standing conventions (not individually numbered)

- **Deferred-work marker:** `// TODO(sprint2): ...` — grep for it at sprint
  planning. (The Week 2 markers are all resolved; anything still tagged for a
  sprint is genuinely outstanding.)
- **Tokens in links** (verification, reset, invite) are 32 random bytes stored
  as SHA-256 hashes only, single-use (`used_at`), with server-side expiry:
  verification 24 h, reset 30 min, invitation 7 days.
- **Authorization happens twice** for sensitive operations: a permission check
  on the controller (`@RequirePermission`, ADR-9), plus an independent scope
  re-check in the service — tenant, and for vacancies who works on them (ADR-11)
  — so a future caller reaching the service another way cannot bypass it.
- **Clients branch on `code`, never on `message`** (`ErrorCode`). Codes are
  only added, never renamed; messages are sentences and may change.
- **404 over 403 for cross-tenant access:** a resource that exists but belongs
  to another tenant is indistinguishable from one that doesn't exist.
- **Refresh tokens are stored hashed (SHA-256) and rotated on every use**; raw
  tokens exist only in transit and in the client.
- **TenantContext lifecycle:** set only by `TenantResolvingFilter`, cleared in
  its `finally` block; guarded by `TenantContextLeakIntegrationTest`.
