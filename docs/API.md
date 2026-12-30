# API Reference

Base path: `/api/v1`. All bodies are JSON.

## Endpoints

**Auth** column: `public` needs no token; `bearer` needs any valid token; `member`
needs a token of an active company user, whatever their role; a key such as
`jobs.manage` needs that permission (see [Roles and permissions](#roles-and-permissions)).

| Method | Path | Auth | Description |
|---|---|---|---|
| POST | `/auth/register` | public | Company onboarding: tenant + its first **Owner**, created `PENDING_VERIFICATION`, with the three default roles. Subdomain optional — generated from the company name when omitted. `409` on duplicate subdomain. |
| POST | `/auth/login` | public | Optional header `X-Tenant-Subdomain` + body `{ email, password }`. Without the header the credentials are tried against every account using the email — see [Signing in without a workspace](#signing-in-without-a-workspace). `401` bad credentials, `403` unverified / invitation not accepted / locked, `409` several accounts match, `429` rate-limited. |
| POST | `/auth/login/select` | public | Second step after a `409 WORKSPACE_SELECTION_REQUIRED`: `{ selectionToken, accountId }` → the same response as `/auth/login`. `401 INVALID_TOKEN` unknown, used or expired token; `400` an account that was not offered; `403` the chosen account is not verified / locked (the token stays usable for another choice). Rate-limited like `/auth/login`. |
| POST | `/auth/verify-email` | public | Consumes a verification token (user *or* candidate) and activates the account. |
| POST | `/auth/resend-verification` | public | New verification link. Always `200` — never reveals whether the address exists. |
| POST | `/auth/refresh` | public | Rotates a refresh token → new pair. Replay of a consumed token → `401`. |
| POST | `/auth/logout` | bearer | Revokes the presented refresh token (idempotent). |
| GET | `/auth/me` | bearer | Current principal's profile (user or candidate), including `roleId`, `roleName` and `permissions`. |
| POST | `/auth/forgot-password` | public | Starts a reset. Always `200`. 30-minute single-use link per matching account. |
| POST | `/auth/password-reset/confirm` | public | Sets a new password and revokes every active session. |
| POST | `/auth/accept-invite` | public | Sets the first password and activates an invited account. |
| GET | `/permissions` | member | The permission catalogue, grouped, with a label and description for each — what a role editor lists. |
| GET | `/roles` | `team.view` | The workspace's roles: Owner, Recruiter, Interviewer first, then custom roles by name; each with its permissions and `memberCount`. |
| GET | `/roles/{id}` | `team.view` | One role. `404` if not in the caller's workspace. |
| POST | `/roles` | `roles.manage` | Creates a custom role `{ name, description?, permissions[] }`. `409` name taken; `422` a permission the caller does not hold, or more than 50 custom roles. |
| PUT | `/roles/{id}` | `roles.manage` | Replaces a role's name, description and permissions. Needs the `version` it was based on: stale → `409 CONCURRENT_UPDATE`. `422` for the Owner role, or granting/revoking what the caller does not hold. Takes effect on the members' next request. |
| POST | `/roles/{id}/duplicate` | `roles.manage` | Copies a role as "Name (copy)". `201`. |
| DELETE | `/roles/{id}?reassignTo={roleId}` | `roles.manage` | Deletes a custom role. Default roles → `422`. A role with members needs `reassignTo`, else `422` naming how many people have it. |
| GET | `/roles/audit` | `roles.manage` | Who changed which role or member, newest first, paged (`size` ≤ 100). |
| GET | `/team` | `team.view` | Members and pending invitations in the caller's tenant, each with `roleId` and `roleName`. |
| POST | `/team/invitations` | `team.invite` | Invites a person into `roleId` (any role but Owner), or into the old `role` `HR_MANAGER` / `INTERVIEWER`. `409` if the email already exists here; `422` a role whose permissions the caller does not hold. |
| POST | `/team/invitations/{userId}/resend` | `team.invite` | Re-sends an invitation. `404` if it isn't in the caller's tenant. |
| DELETE | `/team/invitations/{userId}` | `team.invite` | Revokes a pending invitation. |
| PUT | `/team/members/{userId}/role` | `team.manage` | Moves a member to `{ roleId }`. Only an Owner makes someone an Owner or moves an Owner; the last active Owner cannot be moved (`422`). |
| GET | `/tenant` | member | Full company profile for the authenticated tenant. Used by dashboard header and Settings page. |
| PATCH | `/tenant` | `settings.edit` | Full-replace semantics despite the verb: every editable field must be sent, and an omitted/`null` field clears it — the client is expected to resubmit the whole profile it fetched from `GET`. Returns the full normalized profile. Immutable fields (`subdomain`, `planTier`, `status`) are ignored. `422` if the tenant is `SUSPENDED`. `400` if `benefits`, `industry` or `additionalIndustries` holds a value outside its fixed option set, if `additionalIndustries` has more than 3 entries or is given without an `industry`, or if `name`/`email` is nothing but HTML markup once sanitized. |
| GET | `/tenant/settings` | member | The company's switches: `blindScreeningEnabled`, `aiScreeningDefault`, `candidateMatchingDefault`. |
| PATCH | `/tenant/settings` | `settings.edit` | Changes the switches given; one left out keeps its value. `422` if the tenant is `SUSPENDED`. |
| POST | `/tenant/logo` | `settings.edit` | Upload (or replace) company logo. `multipart/form-data`, field `file`. Allowed: `image/png`, `image/jpeg`, `image/webp`, checked by content. Max 2 MB. Returns full profile with new `logoUrl`. `422` if the tenant is `SUSPENDED`. |
| POST | `/tenant/cover` | `settings.edit` | Upload (or replace) cover image. Max 4 MB. Returns full profile with new `coverImageUrl`. `422` if the tenant is `SUSPENDED`. |
| DELETE | `/tenant/logo` | `settings.edit` | Remove company logo. Idempotent — `204` even when no logo exists. `422` if the tenant is `SUSPENDED`. |
| DELETE | `/tenant/cover` | `settings.edit` | Remove cover image. Idempotent — `204`. `422` if the tenant is `SUSPENDED`. |
| GET | `/public/companies/{subdomain}` | public | Curated public company profile (name, logo, cover, tagline, description, industry and additional industries, website, socials, city, country). `404` for unknown subdomain. |
| POST | `/public/candidates/register` | public | Candidate self-registration (no tenant, globally unique email). Details in [CANDIDATE_API.md](CANDIDATE_API.md). |
| GET | `/candidates/me` | `CANDIDATE` | Current candidate's full profile and active CV metadata. Details in [CANDIDATE_API.md](CANDIDATE_API.md). |
| PUT | `/candidates/me` | `CANDIDATE` | Updates candidate details, photo, talent pool status, and versioned CV (`multipart/form-data`). |
| GET | `/candidates/me/cv/download` | `CANDIDATE` | Downloads the candidate's active CV as a file attachment. |
| GET | `/public/media/candidate/{candidateId}/photos/{filename}` | public | Publicly streams the candidate's avatar image. |
| GET | `/jobs` | member | The vacancies the caller may see (see [Who sees which vacancy](#who-sees-which-vacancy)), newest first, paged (`page`, `size` ≤ 100). Every status, **archived included**, unless `status` is given: `DRAFT`, `PUBLISHED`, `CLOSED`, `ARCHIVED`, or `ACTIVE` (everything not archived). Also `assignedTo=me` or a member's id (recruiter, hiring manager or hiring team), and `department` (whole value, ignoring case). `400` for any other `status` or `assignedTo`. |
| GET | `/jobs/counts` | member | Totals per status of the vacancies the caller may see, e.g. `{"DRAFT":3,"PUBLISHED":12,"CLOSED":0,"ARCHIVED":4}`. Always all four keys. |
| GET | `/jobs/{id}` | member | One vacancy. `404` if it does not exist, **belongs to another tenant**, or is not the caller's to see. |
| GET | `/jobs/{id}/hiring-team` | member | Who works on the vacancy: `recruiter`, `hiringManager` and the rest of the team as `members[]`, each `{ id, firstName, lastName, email, roleName, status }`. |
| PUT | `/jobs/{id}/hiring-team` | `jobs.manage` | Replaces the team: `{ memberIds: [] }` (≤ 50; repeats ignored). Newcomers must be active members of the workspace (`422`). `422` once the vacancy is archived. |
| GET | `/jobs/{id}/stages` | member | The stages the vacancy runs on, sorted by `position` ascending: `[{ id, position, stageType, name, benchmark }]` (`benchmark` only on `INTERVIEW` stages). A copy taken from its template when the vacancy was created — editing, archiving or deleting the template never changes it. Any company member who may see the vacancy may read its stages; `404` (never `403`) like `GET /jobs/{id}`. `[]` for vacancies older than templates. |
| GET | `/jobs/{id}/interview-panels` | member (`jobs.view.all`, `applications.view.all` or vacancy team) | The vacancy's interview rounds in pipeline order, each as `{ stageId, position, name, benchmark, interviewerCount, interviewers }`. The same visibility as `GET /jobs/{id}`, plus members holding `applications.view.all` so the applicant screens can schedule interviews; `404` otherwise. |
| GET | `/jobs/{id}/scorecards` | member | Each interview round of the vacancy in pipeline order, and whether its scorecard is defined: `[{ stageId, stageName, position, defined, criterionCount }]`. Other stage types are left out. Same visibility as `GET /jobs/{id}`; `404` otherwise, another company's vacancy included. |
| GET | `/jobs/{id}/stages/{stageId}/scorecard` | member | One interview round's scorecard: `{ stageId, stageName, maxScore: 10, criteria: [{ id, position, name, guidance, maxScore }], updatedAt }`. `criteria` is `[]` and `updatedAt` `null` while none is defined. `404` if the vacancy is not the caller's to see or the stage is not its own; `422` if the stage is not an interview. |
| PUT | `/jobs/{id}/stages/{stageId}/scorecard` | `jobs.manage` or `interviews.schedule` | Replaces one interview round's scorecard: `{ criteria: [{ name, guidance?, maxScore? }] }`, 1–20 criteria in the order interviewers see them, each scored out of 10 (`maxScore`, if sent, must be `10`). Names (≤ 80) and guidance (≤ 300) are trimmed; blank guidance is stored as none. `400` `VALIDATION_FAILED` for no criteria, more than 20, a blank or too-long name, a name repeated ignoring case (reported on `criteria[i].name`), or another scale; `422` if the stage is not an interview ("Scorecards can only be added to interview stages.") or the vacancy is archived; `404` as for `GET`. Answers the saved scorecard. |
| GET | `/jobs/{id}/board` | member (`applications.view.all` or vacancy team) | The live pipeline board for one vacancy: `{ jobId, blind, thresholds: { auto, manual, fromPipeline }, lastChangedAt, stages: [{ id, name, type, position, count, scorecardDefined }], cards: [{ applicationId, candidateName, score, scoreStatus, reviewStatus, status, appliedAt, stageId, version, semanticMatch, stageEnteredAt }], inactiveCount }`. `score` is the stored hybrid score (`0–100`) and `semanticMatch` is the calibrated vector similarity (`0–100`), both read from `application_match_scores` so they match `/applicants` and `/review` exactly. `stages` is in pipeline order; `count` is active applicants on that stage; `scorecardDefined` is true/false on interview rounds and `null` otherwise. Cards are ordered highest hybrid score first within a stage; active cards first unless `?includeInactive=true` also returns rejected and withdrawn cards. Blind mode is effective when either the vacancy or the company enables it (`vacancy.blindModeEnabled` or `tenant.blindScreeningEnabled`); a card is labelled `Applicant #n` until the applicant reaches the Onboard stage, when the name is revealed. `stageEnteredAt` is when the applicant entered their current stage (used for days-in-stage). `404` if the vacancy is missing, another company's, or outside the caller's scope. |
| POST | `/jobs` | `jobs.manage` | Create a vacancy as `DRAFT` or straight to `PUBLISHED` (`status` in the body; any other value → `400`), on the pipeline of `pipelineTemplateId` (**required**: without it `400` with the field error "Pipeline template is required."). The template's stages are copied to the vacancy in the same transaction. `autoThreshold`, `manualThreshold` (0–100) and `blindModeEnabled` are optional: left out, they are the template's; the manual threshold must end up below the auto one (`422`). `201`. `404` if the template does not exist or is another company's — archived or not, with the same message as an unknown id, so a refusal never confirms a template exists elsewhere; `422` if it is archived ("The selected pipeline template is archived and cannot be used for new jobs."), if published and incomplete, or if `industry` is not one of the company's. The caller is recorded as `createdBy`. The response carries `pipelineTemplateId` (`null` once the template is deleted), `pipelineTemplateName`, `stageCount`, `interviewRoundCount`, `autoThreshold`, `manualThreshold` and `blindModeEnabled`; `PUT /jobs/{id}` may change the thresholds and blind mode, never the template (see below). The name and both counts are frozen when the vacancy is created — renaming or deleting the template later does not change them — and all three are `null` for vacancies older than templates. Every `/jobs` response carries them, the list included, at no extra query. |
| PUT | `/jobs/{id}` | `jobs.manage` | Replace a vacancy's content. Never changes status. Body carries the `version` being edited: stale → `409`. `422` if the vacancy is closed or archived, or is published and the edit would leave it incomplete. `industry`, `aiScreeningEnabled` and `candidateMatchingEnabled` left out keep their values. **Pipeline:** `autoThreshold`, `manualThreshold` (0–100, else `400`) and `blindModeEnabled` may change on a DRAFT or PUBLISHED vacancy; one left out keeps its value, and the manual threshold must end up below the auto one (`422` "The manual threshold must be lower than the auto threshold." — checked against the stored value when only one is sent). `pipelineTemplateId` may be left out or sent back unchanged; any other id → `422` "The pipeline template cannot be changed after a job is created." (once the template is deleted the job's id is `null`, so any id is a change). Sending a setting for a vacancy created before pipeline templates → `422` "This vacancy has no pipeline, so its screening settings cannot be changed." Stages, template name and counts never change on an edit. |
| PATCH | `/jobs/{id}/features` | `jobs.manage` | `{ aiScreeningEnabled?, candidateMatchingEnabled? }` — a switch left out keeps its value. Returns the vacancy. `422` once closed or archived. |
| POST | `/jobs/{id}/publish` | `jobs.publish` | `DRAFT → PUBLISHED`. `422` if not a draft, or not complete (the message lists what is missing). |
| POST | `/jobs/{id}/close` | `jobs.publish` | `PUBLISHED → CLOSED`. Leaves the public board and stops new applications. `422` if not published. |
| POST | `/jobs/{id}/archive` | `jobs.publish` | `CLOSED → ARCHIVED`. Leaves the active lists; the record is kept. `422` if not closed. |
| POST | `/jobs/{id}/duplicate` | `jobs.manage` | Creates a new `DRAFT` pre-filled from this vacancy, from any status, with its hiring team and switches. `201` with the new vacancy; the source is unchanged. |
| GET | `/pipeline-templates` | `pipeline.templates.manage` or `jobs.manage` | The tenant's pipeline templates, newest first, paged (`page`, `size` ≤ 100). Filterable by `search` (name substring) and `includeArchived` (boolean, default false). Without `pipeline.templates.manage` you see active templates only, whatever `includeArchived` says. This is what the job form's template picker reads, so any role that can create vacancies can read it. Writes need `pipeline.templates.manage`. |
| GET | `/pipeline-templates/{id}` | `pipeline.templates.manage` or `jobs.manage` | One pipeline template with its stages in position order. `404` if not found, cross-tenant, or if archived and the caller lacks `pipeline.templates.manage`. |
| POST | `/pipeline-templates` | `pipeline.templates.manage` | Creates a new pipeline template with its ordered stages, benchmarks, and default thresholds (auto, manual, ideal matching switch), and `blindModeEnabled` (default `false`) — vacancies created from it start with that blind-mode setting. `201`. `400` if invalid structure, thresholds, or benchmarks; `409` if active template name exists in tenant. |
| PUT | `/pipeline-templates/{id}` | `pipeline.templates.manage` | Replaces a template's details, stages and thresholds in one transaction; the body carries the full stage list, which replaces the old one. `422` if template is archived. `409` only if the new name conflicts with another active template. Vacancies already created from it keep their own stages. |
| POST | `/pipeline-templates/{id}/archive` | `pipeline.templates.manage` | Archives an active template. Sets status to `ARCHIVED`. Archived templates cannot be selected for new jobs or edited. Idempotent. |
| POST | `/pipeline-templates/{id}/duplicate` | `pipeline.templates.manage` | Duplicates an existing template (its stages, thresholds, ideal matching and blind mode), appending `(Copy)` or `(Copy N)` to the name. `201`. Source template is unchanged. |
| DELETE | `/pipeline-templates/{id}` | `pipeline.templates.manage` | Permanently deletes a template and its stages. `204`. `404` if not found or cross-tenant. |
| GET | `/public/jobs` | public | Public job board: `PUBLISHED` vacancies across all companies, paged (`page`, `size` ≤ 50), filtered on the server — see [Public job search](#public-job-search). |
| GET | `/public/jobs/filters` | public | Everything the board can be filtered by right now, each with its count: categories, locations, industries, employment and workplace types, and the span of stated pay per pay period and currency. |
| GET | `/public/jobs/{slugOrId}` | public | One published advert in full, by the `slug` from a board card or by id. `404` unless it is currently published. |
| POST | `/public/jobs/{slugOrId}/applications` | `CANDIDATE` | Applies to a published job. The optional multipart part `resume` (PDF, DOC or DOCX, up to 5 MB) is kept with this application only: the profile's CV and the Talent Pool are untouched. Without it, the profile's active CV is used. `401`/`403` unless signed in as a candidate, `409` when already applied, `413`/`415` for a file that is too large or of another type. |
| POST | `/applications/jobs/{jobId}` | `CANDIDATE` | Submits one application to a published job. Duplicate submissions return `409`. |
| GET | `/applications` | `CANDIDATE` | Lists the signed-in candidate's applications and current statuses, newest first. Each row carries `currentStageId`, `currentStageName` and `currentStageType` so the candidate's progress steps follow the application's real stage. |
| GET | `/applications/{applicationId}` | `CANDIDATE` | Gets one application owned by the signed-in candidate. |
| DELETE | `/applications/{applicationId}` | `CANDIDATE` | Withdraws an application and notifies the company's active members holding `applications.view.all` (by default Owners and Recruiters). Idempotent when already withdrawn. `422` once rejected. |
| GET | `/applications/tenant` | company member | The company's applicants, newest first. With `applications.view.all`, all of them; otherwise only those to vacancies you work on (created, recruit for, manage, or are on the hiring team or an interview panel of). |
| PATCH | `/applications/{applicationId}/status` | `applications.manage` | Body `{ status, version? }`. Allowed: `APPLIED` → `IN_REVIEW`, `SHORTLISTED`, `REJECTED`; `IN_REVIEW` → `SHORTLISTED`, `REJECTED`; `SHORTLISTED` → `IN_REVIEW`, `REJECTED`; `REJECTED` → `IN_REVIEW`, `SHORTLISTED`. Anything else, and any change to a withdrawn application, answers `422`. Asking for the current status changes nothing. `SHORTLISTED` moves the applicant to the first interview stage, unless they are already at an interview or beyond, and answers `422` `SCORECARD_REQUIRED` (with `details.stageId`) while that round has no scorecard; `REJECTED` emails the candidate. With `version` (from `/review`), a stale copy answers `409`. Without `applications.view.all`, only for applicants to vacancies you work on; any other applicant answers `404`, as if it did not exist. |
| GET | `/overview` | company member | The Overview page's figures: open jobs, applicants per kind of stage, top candidates, people in interviews and recent activity — see [Overview](#overview). |
| GET | `/applicants/vacancies` | company member | The vacancies whose applicants you may review, each with its counts. `status=published` (default) or `closed`; archived vacancies are never listed. |
| GET | `/jobs/{id}/applicants` | member (`applications.view.all` or vacancy team) | One ranked, filtered page of the vacancy's applicants for the dashboard: `{ content: [{ applicationId, candidateName, email, appliedAt, score, semanticMatch, scoreStatus, reviewStatus, matchedSkills, missingSkills, currentStage }], page, size, totalElements, totalPages, counts, thresholds, blindMode, lastChangedAt }`. `score` is the stored hybrid score (`0–100`: `0.55` calibrated vector + `0.30` core skills + `0.15` preferred skills, renormalized when optional buckets or CV text are absent), and `semanticMatch` is the calibrated vector similarity (`0–100`, `0.75–0.91` stretched to `0–100` for `gemini-embedding-001`). Both are sorted and paged in SQL from `application_match_scores` with unscored rows last. Query options: `band` (`all`, `auto`, `manual`, `pending`, `rejected`, `withdrawn`), `q` (name/email substring, ignored in blind mode), `sort` (`default`, `score`, `semanticMatch`, `appliedAt`, `name`; also accepts `semantic_match`), `direction` (`asc`/`desc`), `page`, `size` (max 100). Effective blind mode (vacancy or company setting) shows `candidateName` as `Applicant #n` and `email` as `null` until the applicant reaches Onboard; `matchedSkills` and `missingSkills` remain visible because they contain only job requirement labels. `404` if the vacancy is outside the caller's scope; `400` for invalid query options. |
| GET | `/jobs/{id}/applicants/summary` | company member | The same counts and when anything last changed; cheap, for polling. |
| GET | `/applications/{applicationId}/review` | member (`applications.view.all` or vacancy team) | One application as the recruiter's panel shows it: `{ candidate, application, score, thresholds, stages, currentStageId, history, cv }`. When scored, `score` is `{ status, overallScore, semanticMatch, outcome, autoThresholdUsed, manualThresholdUsed, modelVersion, scoredAt, matchedSkills, missingSkills }` from `application_match_scores` (`overallScore` is the hybrid `0–100` score; `semanticMatch` is the calibrated vector `0–100` score). Effective blind mode (vacancy or company setting) hides `candidate` as `Applicant #n` with null contact and location fields until the applicant's current stage is Onboard; then the real name, email, phone and address are returned. While hidden, `cv.fileName` is just `CV`, and `cv.maskedText` holds the CV text with name, contact details and university masked (otherwise it is null). `history` is oldest first: each line is `{ type, at, fromStage, toStage, fromReviewStatus, toReviewStatus, actorName, reason, score, heldForScorecard, origin }`; `origin` is `SYSTEM`, `AUTOMATIC` or `MANUAL`. `404` if the application is missing, another company's or outside the caller's scope. |
| POST | `/applications/{applicationId}/advance-to-interview` | `applications.manage` | Sends an applicant nobody has decided on yet (`PENDING_SCREENING` or `MANUAL_REVIEW`) to the vacancy's first interview round: `{ version }`. `422` `SCORECARD_REQUIRED` (with `details.stageId`) and the message "The scorecard for this interview has not been defined yet; please define it before advancing candidates to the interview stage." while that round has no scorecard; `422` for an applicant already advanced, rejected or withdrawn; `409` `CONCURRENT_UPDATE` on a stale `version`.  |
| POST | `/applications/{applicationId}/interviews` | `interviews.schedule` | Books an interview for a candidate currently in an interview stage. Body `{ stageId, date, time, timeZone, durationMinutes?, locationType, location, panelUserIds }`: `stageId` is one of the vacancy's interview rounds; `date` is `YYYY-MM-DD`, `time` is `HH:mm` local to the IANA `timeZone`; `durationMinutes` defaults to 60; `locationType` is `IN_PERSON` or `ONLINE` (an `http(s)` meeting link); interviewers must come from that round's configured panel. `201` returns the interview with `{ panel, history, feedback, feedbackSummary }`. `409` when a selected interviewer is already booked at an overlapping time; `422` outside an interview stage, a non-interview round, an archived vacancy, an unknown time zone, an invalid online link, or an inactive/wrong-round interviewer; `403` without permission; `404` for an application or round outside the caller's scope. |
| GET | `/applications/{applicationId}/interviews` | member (`applications.view.all` or vacancy team) | Every interview booked for the application, earliest first, with its round, UTC start/end, time zone, place/link, status, panel, change history, submitted feedback and averaged result. Same visibility as `/review`; `404` otherwise. |
| GET | `/interviews/{interviewId}` | member (`applications.view.all` or vacancy team) | One interview with the same details. `404` when missing, another company's or outside the caller's scope. |
| PATCH | `/interviews/{interviewId}` | `interviews.schedule` | Reschedules an interview (same body as scheduling except `stageId`): changes the date/time/time zone, place/link and/or panel. `200` returns the updated interview with status `RESCHEDULED` and a new `RESCHEDULED` history entry holding the previous and new state. `409` on a double booking; `422` when cancelled, feedback has started, the vacancy is archived or an input is invalid; `403` without permission; `404` outside scope. |
| POST | `/interviews/{interviewId}/cancel` | `interviews.schedule` | Cancels an interview, recording a `CANCELLED` history entry and returning the interview with status `CANCELLED`. Idempotent once cancelled; `422` after feedback has been recorded. `403` without permission; `404` outside scope. |
| POST | `/interviews/{interviewId}/feedback` | `interviews.conduct` and on the interview's panel | Submits one panellist's feedback: `{ recommendation: STRONG_HIRE \| HIRE \| NO_HIRE \| STRONG_NO_HIRE, notes?, scores: [{ criterionId, score }] }`. Every criterion of the round's scorecard must be scored once with a whole number 0–10; notes are plain text. `201`-style `200` returns the interview; `409` if this panellist already submitted; `422` on a cancelled interview or when results are already complete; `400` for a missing/extra criterion or out-of-range score; `403` for someone not on this interview's panel; `404` for another company's interview. When the last panellist submits, the average of all criterion scores is scaled to 0–100 and compared with the round's benchmark: at or above keeps the candidate waiting for a recruiter to move; below rejects the application, emails the candidate once and appends an `INTERVIEW_RESULT` history line. |
| GET | `/interviews/mine` | company member | The signed-in company member's own interviews where they are on the panel, with candidate names masked under the effective blind-hiring rule, plus `feedbackSubmitted` per interview. Never returns other people's interviews. |
| GET | `/candidates/me/interviews` | `CANDIDATE` | The signed-in candidate's own interviews (upcoming and past, including rescheduled/cancelled status), with job title, round, UTC start/end, time zone, place/link and panel names. Never includes criterion scores, notes or results. |
| PATCH | `/applications/{applicationId}/stage` | `applications.manage` | Moves an applicant to another stage of their vacancy: `{ stageId, version }`. Returns the updated `ApplicantReview` (with the same blind-mode visibility rule as `GET /review`). Moving past screening (interview or onboard) from `PENDING_SCREENING`, `MANUAL_REVIEW` or an AI `AUTO_ADVANCED` candidate held for a missing scorecard marks the applicant `ADVANCED_BY_RECRUITER`, candidate status `SHORTLISTED`, and records `decidedAt`/`decidedBy`; one `STAGE_CHANGED` history line (origin `MANUAL`) is written. `422` `SCORECARD_REQUIRED` (with `details.stageId`) if the target interview round has no scorecard; `422` if the application was rejected or withdrawn; `409` `CONCURRENT_UPDATE` on a stale `version`; `404` if the application, stage or vacancy visibility is not the caller's. |
| GET | `/applications/{applicationId}/history` | member (`applications.view.all` or vacancy team) | The application's stage history in time order: `[{ type, at, fromStage, toStage, fromReviewStatus, toReviewStatus, actorName, reason, score, heldForScorecard, origin }]`. `origin` is `SYSTEM` (platform/candidate), `AUTOMATIC` (AI screening) or `MANUAL` (a company member acted, named in `actorName`). `heldForScorecard` is true on an `AI_SCREENED` line when auto-advance was held in screening because the interview round had no scorecard. Interview results are recorded as `INTERVIEW_RESULT`, with the averaged score and pass mark in `reason`. Same visibility as `/review`; `404` otherwise. |
| GET | `/applications/{applicationId}/cv` | company member | The CV the candidate applied with. `disposition=inline` shows a PDF in the page; anything else downloads. `422` while blind mode hides the candidate (until Onboard). |
| POST | `/jobs/{id}/applicants/bulk-move` | `applications.manage` | Moves 1–50 applicants to one stage of the vacancy's pipeline, all of them or none: `{ stageId, applicationIds }`. Answers `{ stageId, movedIds, alreadyInStageIds }`; each moved applicant gets one `STAGE_CHANGED` history entry, and those already in the stage are left alone. Moving someone past screening (interview or onboard) from `PENDING_SCREENING`, `MANUAL_REVIEW` or `AUTO_ADVANCED` marks them `ADVANCED_BY_RECRUITER`, candidate status `SHORTLISTED`. `422` `SCORECARD_REQUIRED` (with `details.stageId`) if the stage is an interview without a scorecard; `422` if any applicant was rejected or has withdrawn; `404` if the vacancy, the stage or any applicant is missing, another company's or outside the caller's visibility; `409` `CONCURRENT_UPDATE` if someone else changed one of them meanwhile. |
| GET | `/jobs/{jobId}/cv-matches` | company member | The CVs closest to a published vacancy, best first: `{ jobId, matches: [{ jobId, cvId, candidateId, score, rawScore, modelVersion, source, matchedSkills, missingSkills }] }`. `score` (`0.0–1.0`) is the hybrid match score; `rawScore` is the raw `pgvector` cosine similarity. Only CVs sent with an application to it, or active CVs of candidates in the talent pool. `limit` defaults to 20, at most 100. `404` outside your vacancy visibility; `422` if the vacancy is not published. |
| GET | `/jobs/{jobId}/cvs/{cvId}/match` | company member | One such CV's match (`{ jobId, cvId, candidateId, score, rawScore, modelVersion, source, matchedSkills, missingSkills }`). `404` if the CV is not one of those. |

Every endpoint must carry an authorization annotation; `EndpointAuthorizationDriftTest`
fails the build otherwise. It also fails the build if a company endpoint checks one
of the old role names (`COMPANY_ADMIN`, `HR_MANAGER`, `INTERVIEWER`): those stay on
members of the default roles even after an Owner edits the role, so they would
ignore the role editor. Company endpoints check permissions only (ADR-9).

### Roles and permissions

A role is a named set of permissions. Every workspace starts with three default
roles; anyone with `roles.manage` can add custom ones. Endpoints check
permissions, never role names.

| Group | Key | What it allows | Owner | Recruiter | Interviewer |
| --- | --- | --- | :-: | :-: | :-: |
| Team | `team.view` | See members and pending invitations | ✓ | | |
| Team | `team.invite` | Invite, re-send, revoke (needs `team.view`) | ✓ | | |
| Team | `team.manage` | Change a member's role (needs `team.view`) | ✓ | | |
| Team | `roles.manage` | Create, edit, delete roles (needs `team.view`) | ✓ | | |
| Company | `settings.edit` | Company profile, logo, cover, settings | ✓ | | |
| Vacancies | `jobs.view.all` | See every vacancy (otherwise only the ones you work on) | ✓ | ✓ | |
| Vacancies | `jobs.manage` | Create, edit, duplicate, staff, switch features | ✓ | ✓ | |
| Vacancies | `jobs.publish` | Publish, close, archive (needs `jobs.manage`) | ✓ | ✓ | |
| Hiring | `pipeline.templates.manage` | Pipeline templates | ✓ | | |
| Hiring | `applications.view.all` | See applicants to every vacancy | ✓ | ✓ | |
| Hiring | `applications.manage` | Move and reject applicants | ✓ | ✓ | |
| Interviews | `interviews.schedule` | Schedule interviews, pick interviewers, add the meeting link | ✓ | ✓ | |
| Interviews | `interviews.conduct` | Join interviews you are invited to, submit feedback | ✓ | | ✓ |

- **Owner** always holds every permission and cannot be edited or deleted.
  Recruiter and Interviewer can be edited but not deleted.
- Guardrails (`422`): nobody grants, or takes away, a permission they do not hold
  themselves; only an Owner makes someone an Owner or moves an Owner; a workspace
  always keeps one active Owner; a role in use is deleted only with `reassignTo`.
  Every change is recorded (`GET /roles/audit`).
- A change applies on the affected members' **next request** — permissions are
  resolved per request, not read from the token.
- Login and `/auth/me` return `role` (the old name: `COMPANY_ADMIN`,
  `HR_MANAGER`, `INTERVIEWER`, or `CUSTOM` for a custom role — kept for older
  clients), `roleId`, `roleName` and `permissions` (keys, in catalogue order).
  Show and hide UI by `permissions`.

### Signing in without a workspace

The sign-in modal sends only `{ email, password }`. One email can belong to
several accounts — the same person in two companies, or a company member who is
also a candidate — so the password is checked against all of them:

- **One match** — signed in, as before.
- **Several matches** — `409` with `code: "WORKSPACE_SELECTION_REQUIRED"` and:

  ```json
  "details": {
    "selectionToken": "…", "expiresInSeconds": 120,
    "accounts": [
      { "accountId": "…", "type": "COMPANY", "workspaceName": "Acme", "subdomain": "acme",
        "logoUrl": "…", "roleName": "Recruiter" },
      { "accountId": "…", "type": "CANDIDATE", "roleName": "Candidate" }
    ]
  }
  ```

  Companies come first by name, then a `PLATFORM` account, then the candidate
  one. Show the list; send the choice to `POST /auth/login/select`. The token is
  single-use and lasts two minutes; nothing is signed in until it is redeemed.
- **No match** — the usual `401`, and every account checked counts a failed
  attempt. Locked accounts are never password-checked on this path; when every
  account is locked the answer is `403 ACCOUNT_LOCKED` with the earliest unlock.

Sending `X-Tenant-Subdomain` skips all of this and signs in to that workspace.

### Who sees which vacancy

- With `jobs.view.all`: every vacancy in the company.
- Without it: only the vacancies the person **works on** — ones they created
  (`createdBy`), recruit for (`assignedRecruiterId`), manage (`hiringManagerId`) or
  are on the hiring team of (`/jobs/{id}/hiring-team`).
- Every other vacancy answers `404`, for reads and writes alike. Writes still need
  their own permission on top.
- The hiring team decides visibility only; what a member may do is their role's.

### Industries

`industry` (the main one) and `additionalIndustries` (up to 3 more) take values
from this list, matched like the checkbox sets below and stored as shown:

`Information Technology`, `Finance & Banking`, `Healthcare`, `Education`,
`Retail & E-commerce`, `Manufacturing`, `Hospitality & Leisure`,
`Construction & Engineering`, `Logistics & Transport`, `Other`.

A vacancy's `industry` must be one of its company's. Left out, a new vacancy takes
the company's main industry and an edit keeps the current one; a value the
company does not list is `422` naming the ones it does. A company with no
industry can still publish — its vacancies have none. A vacancy keeps its
industry if the company later drops it.

### Feature switches

| Where | Field | Effect |
| --- | --- | --- |
| Vacancy | `aiScreeningEnabled` | Score incoming applications against the vacancy (PB-015). |
| Vacancy | `candidateMatchingEnabled` | Suggest talent-pool candidates who fit it (PB-015). |
| Company | `blindScreeningEnabled` | Reviewers see applications without who sent them. |
| Company | `aiScreeningDefault`, `candidateMatchingDefault` | What a **new** vacancy starts with; existing vacancies keep their own. |

All start off. They are stored only — the screening and matching that read them
arrive with their modules.

### Checkbox option sets

`workModes`, `benefits`, `employmentTypes` and `jobLevels` accept only the values below. Matching folds case, punctuation and `&`/`and`, so `remote_hybrid` and `REMOTE-HYBRID` are the same option; whatever is sent is stored in the canonical spelling shown here, which is what `GET` returns.

`benefits` is the one set expressed as **ids** rather than prose. The label a candidate reads lives in the frontend catalogue, so a perk can be reworded without migrating tenant rows, and the stored value stays filterable.

| Field | Accepted values |
| --- | --- |
| `benefits` | `REMOTE_HYBRID` (Remote / hybrid work), `FLEXIBLE_HOURS` (Flexible working hours), `HEALTH_INSURANCE` (Health insurance), `TRAINING` (Training & development), `PAID_LEAVE` (Generous paid leave), `PARENTAL_LEAVE` (Parental leave), `PERFORMANCE_BONUS` (Performance bonus), `STOCK_OPTIONS` (Stock options), `WELLBEING` (Wellbeing & gym support), `TRANSPORT` (Transport allowance), `MEALS` (Meals provided), `RELOCATION` (Relocation support), `CAREER_DEVELOPMENT` (Career development) |
| `workModes` | `Remote`, `Hybrid`, `On-site` |
| `employmentTypes` | `Full-time`, `Part-time`, `Contract`, `Internship`, `Temporary`, `Freelance` |
| `jobLevels` | `Intern`, `Junior`, `Mid-level`, `Senior`, `Lead`, `Manager`, `Director` |

The source of truth is `ProfileTaxonomy`; `ProfileTaxonomyDriftTest` fails the build if this set (and the industry list) and the DTO's `@AllowedValues` drift apart.

### Vacancy lifecycle

```
DRAFT ──publish──▶ PUBLISHED ──close──▶ CLOSED ──archive──▶ ARCHIVED
```

One-way: there is no reopen, unpublish or unarchive, and no delete. Any other
move is a `422` whose `message` names the rule and the vacancy's real state, e.g.
*"Only a published vacancy can be closed. This vacancy is a draft."*

| Status | Dashboard | Public board | New applications | Editable (`PUT`, features) | Hiring team |
| --- | --- | --- | --- | --- | --- |
| `DRAFT` | listed | hidden (`404`) | — | yes; may be incomplete | yes |
| `PUBLISHED` | listed | **listed** | accepted until the deadline day ends | yes; must stay complete | yes |
| `CLOSED` | listed | hidden (`404`) | refused | no (`422`) | yes |
| `ARCHIVED` | only with no `status` filter or `status=ARCHIVED` | hidden (`404`) | refused | no (`422`) | no (`422`) |

- **Complete** (required to be `PUBLISHED`): `title`, `department`, `location`,
  `employmentType`, `workplaceType`, `jobSummary`, `jobDescription`, at least one
  `keyResponsibilities` and one `requiredSkills`, and an `applicationDeadline` on
  or after today **in the tenant's timezone** (UTC if the profile has none).
  Failing this is a `422` with one sentence listing everything missing.
- **Shape rules** (lengths, ranges, enum values) apply in every state and are `400`.
  **Cross-field rules** are `422`: salary maximum below minimum; a salary without
  `currency` and `payPeriod`; an unknown `recruitmentPipelineId`; an
  `assignedRecruiterId` / `hiringManagerId` that is not an active user of the
  tenant; an `industry` the company does not list.
- `message` on `400`/`422` from these endpoints is written for the recruiter and
  is safe to show as is.
- Every write returns the vacancy **as now stored**, with `publishedAt` /
  `closedAt` / `archivedAt` set on entering each state and never cleared.
  `version` is the optimistic-lock counter to send back on `PUT`.
  `applicantCount` is `null` until the applications module exists. `createdBy` is
  `null` for vacancies filed before it was recorded. `tenantId` is never in a
  response.
- All free text is HTML-stripped before storage (the advert is rendered publicly).
- **Duplicate** copies the content, appends ` (copy)` to the title, clears the
  deadline, and keeps an assignee or hiring-team member only if they are still an
  active member. It keeps the source's industry while the company still lists it.
- **Applications**: other modules must not read a vacancy's status themselves.
  The job module exposes `VacancyApplicationGate.requireOpen(vacancyId)`, to be
  called inside the transaction that stores an application.

### Public job search

`GET /public/jobs` — every parameter is optional; they combine with AND. All of
them run on the server over every published vacancy, so totals and pages are
right whatever is filtered.

| Param | Matches | Notes |
| --- | --- | --- |
| `q` | title, required and preferred skills, department, summary, location, description, responsibilities | Full-text, ranked: a hit in the title outranks one in the body. Word forms match (`engineers` finds *Engineer*). Supports `"exact phrase"`, `OR`, and `-exclude`. Any input is safe — it can never produce an error. |
| `category` | the vacancy's `department`, whole value | Case-insensitive. Use a value from `/public/jobs/filters`. |
| `location` | anywhere in the vacancy's `location` | Case-insensitive: `colombo` finds *Colombo, Sri Lanka*. |
| `industry` | the vacancy's industry | One of the [listed industries](#industries), spelling forgiven; any other value is `400`. |
| `employmentType` | any of the values | `FULL_TIME`, `PART_TIME`, `CONTRACT`, `INTERNSHIP`, `TEMPORARY`. Repeat the parameter or separate with commas. |
| `workplaceType` | any of the values | `ON_SITE`, `REMOTE`, `HYBRID`. |
| `minExperience`, `maxExperience` | years the vacancy asks for | 0–50. A vacancy that names none asks for none (0). |
| `salaryOnly` | vacancies that state their pay | `true` / `false`. |
| `payPeriod`, `currency`, `salaryMin`, `salaryMax` | stated pay overlapping the range | `HOURLY` / `MONTHLY` / `ANNUAL`; `currency` is a code such as `LKR`. A range needs a `payPeriod` — pay in different periods does not compare (`400`). A one-sided salary is a range of one point. |
| `sort` | — | `relevant` (default: best `q` match first) or `newest`. |
| `page`, `size` | — | `size` is capped at 50; out-of-range values are clamped, not rejected. |

Without `q`, or with `sort=newest`, results are newest first. Each card carries
`slug` (use it in the advert's URL; it keeps resolving after a title edit),
`industry`, and `acceptingApplications` (`false` once the deadline has passed).
Cards and adverts never include tenant ids, status, version, assignees or
screening questions.

Results are read live on every request — a publish, edit or close is visible on
the very next call.

### Overview

`GET /overview` answers `{ scope, jobs, applicants, stages, topCandidates, interviews, activity }`.

| Field | What it holds |
|---|---|
| `scope` | `{ allJobs, allApplicants }`: whether the figures are the whole company's. Jobs follow `jobs.view.all` and everything about applicants follows `applications.view.all`; without one, that part covers only the vacancies you work on. |
| `jobs` | `{ open, drafts, total }`. `total` counts every status, so zero means none was ever created. |
| `applicants` | `{ active, awaitingReview, inInterview, rejected, withdrawn }`, over published vacancies only. Active is neither rejected nor withdrawn; awaiting review is `PENDING_SCREENING` or `MANUAL_REVIEW`. |
| `stages` | `[{ type, count }]`, always all four kinds in pipeline order. The counts add up to `applicants.active`; an application on no stage counts as `POST_APPLICATION`. |
| `topCandidates` | Up to 5 `{ person, score, thresholds, appliedAt }`: the best stored hybrid match scores among applicants awaiting review (from `application_match_scores`). |
| `interviews` | Up to 5 `{ person, stageName, interviewers, yours, since }`: who is in an interview round now, your own rounds first, then the longest waiting. |
| `activity` | The latest 8 `{ id, person, type, toStage, toStatus, actorName, origin, at }`, closed vacancies included. Reasons are never sent. |

`person` is `{ applicationId, jobId, jobTitle, name, blind }`. While blind mode hides an applicant (until Onboard), `name` is "Applicant #n", the same number as on the applicant list.

### Match scores

An application's score is stored in `application_match_scores` (`V39`) whenever its CV embedding, vacancy embedding, vacancy skills, or application is created/updated. On startup, `ApplicationMatchScoreBackfill` automatically backfills any missing or stale rows in batches of `200` until none remain (no `AI_EMBEDDING_BACKFILL` flag or embedding client required; zero AI calls). It combines calibrated `pgvector` cosine similarity (`0.55`, stretching `0.75–0.91` to `0–100` for `gemini-embedding-001`) with deterministic whole-token skill coverage (`0.30` core, `0.15` preferred), renormalized when optional buckets or CV text are missing, rounded `HALF_UP`.

The `0.75–0.91` calibration bounds came from measuring `165` IT×IT pairs (`11` IT demo CVs × `15` published IT vacancies) on `gemini-embedding-001` (`min = 0.7544`, `p25 = 0.7874`, `median = 0.8007`, `p75 = 0.8180`, `max = 0.9073`).

The applicants dashboard (`/applicants`), review panel (`/review`), pipeline board (`/board`), and Overview (`/overview` `topCandidates`) all read this same stored row, so scores always match across every screen and sorting/paging stays 100% in SQL. It is `PENDING` while either embedding is missing. In `/review`, `score.outcome` says which band of the vacancy's thresholds the score falls in (defaults: `80` auto, `70` manual); it is advice only.

- **Note (product sign-off required):** Default `80/70` thresholds and existing tenant overrides were originally chosen for raw cosine scores. Because `score` now reflects the calibrated hybrid score (`0.75–0.91` stretched to `0–100` blended with skill coverage), outcomes for existing applicants change relative to raw cosine. Confirm final threshold values with product before enabling automated actions.

No score moves, rejects or emails anyone. A new application stays `PENDING_SCREENING` until a recruiter acts on it. `AUTO_ADVANCED` applicants, and `AI_SCREENED` history lines with `heldForScorecard`, date from before scores became embeddings.

A recruiter's rejection emails the candidate once, naming the vacancy and never the score. That mail is not stored in the tenant notifications table.

## Error model

Every failure returns the uniform envelope:

```json
{ "timestamp": "...", "status": 400, "error": "Bad Request",
  "code": "VALIDATION_FAILED",
  "message": "admin.password: Use a password of 8 to 72 characters.",
  "path": "/api/v1/auth/register",
  "fieldErrors": [ { "field": "admin.password", "message": "Use a password of 8 to 72 characters." } ] }
```

- `code` is the contract: branch on it, never on `message`. Codes are only ever
  added, never renamed.
- `message` is a sentence for people and may be reworded.
- `fieldErrors` appears only on `VALIDATION_FAILED` — one entry per invalid field,
  to show next to its input. `details` appears only for codes that carry a
  payload (today, `WORKSPACE_SELECTION_REQUIRED`).

| Status | Codes |
| --- | --- |
| 400 | `VALIDATION_FAILED`, `INVALID_REQUEST`, `MALFORMED_REQUEST`, `INVALID_PARAMETER`, `MISSING_HEADER` |
| 401 | `INVALID_CREDENTIALS`, `AUTHENTICATION_REQUIRED`, `INVALID_TOKEN` |
| 403 | `ACCESS_DENIED`, `ACCOUNT_NOT_VERIFIED` (offer a new verification email), `INVITATION_NOT_ACCEPTED` (point to the invitation email), `ACCOUNT_LOCKED` |
| 404 | `NOT_FOUND` — missing **or cross-tenant**, indistinguishable on purpose |
| 405 | `METHOD_NOT_ALLOWED` |
| 409 | `CONFLICT`, `CONCURRENT_UPDATE` (reload, then retry), `WORKSPACE_SELECTION_REQUIRED` |
| 413 / 415 | `PAYLOAD_TOO_LARGE`, `UNSUPPORTED_MEDIA_TYPE` |
| 422 | `BUSINESS_RULE` |
| 429 | `RATE_LIMITED` |
| 500 | `INTERNAL_ERROR` — the message carries an opaque correlation id; the stack trace stays in the logs |

## Security behavior

- **Account lockout**: 5 consecutive failed logins lock an account for 15 minutes
  (`403` with retry timing). Applies to company users and candidates.
- **Login rate limit**: 10 requests/minute per IP on `/auth/login`,
  `/auth/login/select`, `/auth/forgot-password`, `/auth/resend-verification` →
  `429` + `Retry-After`.
- **Tenant identity** comes only from the JWT claim or the `X-Tenant-Subdomain`
  header — never from a request body or path parameter.
- **Permissions** are resolved on every request from the member's current role
  (cached for at most a minute, and dropped at once when a role or member
  changes), so a token issued before a change never carries stale rights.
- **Anti-enumeration**: identical generic `401` for unknown tenant/email/wrong
  password; always-`200` on forgot-password and resend-verification; `404` (not
  `403`) for cross-tenant resources and for vacancies a member may not see.
- **Company profile free-text fields** (`name`, `tagline`, `description`,
  `culture`, `mission`, `vision`, `legalName`, address fields, and every
  tag-input list) are HTML-stripped server-side before persistence — plain
  text in, plain text out, no entity-encoding. URL fields (`website`,
  `linkedinUrl`, …) accept only `http`/`https` schemes; anything else
  (`javascript:`, `data:`, `file:`, …) is rejected with `400`.

## Email-linked flows (verification, reset, invitations)

The links for these flows are delivered by email. In the default **console
mode** (no `RESEND_API_KEY` set) nothing is sent — every link is written to the
backend log prefixed `[EMAIL-CONSOLE]`; copy it into the browser. With a Resend
key set, mail is sent asynchronously (see `infra/.env.example` for the
deliverability caveats and required variables).

End-to-end local walkthrough (console mode):

1. Register a company (`POST /auth/register`).
2. Copy the `/verify-email?token=…` link from the backend log → verify.
3. Log in (`POST /auth/login`) with the `X-Tenant-Subdomain` header.
4. Invite someone (`POST /team/invitations` with a `roleId` from `GET /roles`) →
   accept via the logged `/accept-invite?token=…` link → log in.
5. Register a candidate (`POST /public/candidates/register`) → verify → log in
   with no tenant header.
6. `POST /auth/forgot-password` → confirm via the logged `/reset-password?token=…`
   link (all existing sessions are revoked).

## CV Details, Unsupported CVs, Ideal-Person Mode, Auto-Decisions & Override

### Structured CV details (`candidate_cv_details`, V40)
- `GET /api/v1/candidates/me/cv/details` (`CANDIDATE`): returns the active CV's 11 separate fields (`fullName`, `email`, `phone`, `location`, `summary`, `experienceYears`, `skills`, `experience[]`, `education[]`, `certifications`, `languages`), `detailsStatus`, `editedByCandidate`, `version`, and `warning`. Missing scalars are `null`, missing lists are `[]` (UI renders `"Not found"`).
- `PUT /api/v1/candidates/me/cv/details` (`CANDIDATE`): saves candidate corrections with `@Version` optimistic locking (`409 CONCURRENT_UPDATE`). Does **not** re-embed `cv_embeddings` or mutate account/NIC fields. Never overwritten by async extraction.
- AI sidecar `POST /api/v1/extract-details`: parses PDF/DOCX via the existing extraction + OCR fallback and returns 11 separate fields; skips Gemini detail extraction when `empty_or_scanned` is `true`.

### Unsupported CV warning (`UNSUPPORTED_CV`)
- When extraction settles on `EMPTY_OR_SCANNED` or `FAILED` after fallback + OCR, candidate and recruiter endpoints attach:
  `{ "code": "UNSUPPORTED_CV", "label": "Unsupported CV", "message": "..." }`.
- Scores stay `null` (`scoreStatus: "UNSUPPORTED_CV"`) — never `0` — and applications move to `MANUAL_REVIEW` with `SCREENING_SKIPPED`.

### Ideal-person mode (stored only, V41)
- `job_vacancies.ideal_person_mode` accepts `OFF`, `EXTRA_SCORE`, or `RULE` on `IdealMatchingRequest`, `IdealMatchingResponse`, `JobVacancyResponse`, and `ScreeningProfileResponse` (keeping `idealMatchingEnabled` synced). Ideal-person scoring is deferred to the next sprint.

### Threshold auto-decisions & authorized override (`applications.override`, V41)
- `final_score >= autoThreshold` → `AUTO_ADVANCED` (first `INTERVIEW` stage, or held/kept at `SCREENING` if no `INTERVIEW` stage or scorecard missing).
- `manualThreshold <= final_score < autoThreshold` → `MANUAL_REVIEW` (`SCREENING`, `IN_REVIEW`).
- `final_score < manualThreshold` → `AUTO_REJECTED` (`ApplicationStatus.REJECTED`, `SCREENING`); Rejected tabs/counts aggregate `AUTO_REJECTED` + `REJECTED`.
- `POST /api/v1/applications/{applicationId}/override-decision` (`@RequirePermission("applications.override")`, default for `OWNER` and `RECRUITER`):
  - Request: `{ "targetStatus": "ADVANCED_BY_RECRUITER" | "REJECTED" | "MANUAL_REVIEW", "version": 1, "reason": "..." }` (mandatory sanitized reason, max 500 chars).
  - Allowed only on automated decisions: `AUTO_REJECTED` → `ADVANCED_BY_RECRUITER` only; `AUTO_ADVANCED` → `REJECTED` or `MANUAL_REVIEW`.
  - Records `DECISION_OVERRIDDEN` in `application_stage_events` with `metadata.overridden = true`. No emails sent this sprint.
  - Errors: `400` blank/HTML-only/oversized reason, `401` unauthenticated, `403` missing `applications.override`, `404` other company/out of scope, `409 CONCURRENT_UPDATE` stale `version`, `422` illegal transition or missing interview scorecard.
