# Demo data

A ready-made, **IT-only** dataset for presentations and `pgvector` matching
benchmarks: three tech companies, their hiring teams, 22 IT vacancies in every
state, pipeline templates, 11 IT candidates (Senior, Mid, and Intern levels),
and 24 applications. Loaded by `DemoDataSeeder`, only when the backend runs
with the `demo` profile, and only into a database that does not have it yet.

**Every account's password is `TalentPipe@2026`** (set in `application-demo.yml`;
export `DEMO_PASSWORD` before seeding to use another).

All addresses use the reserved `.test` domain, so nothing can ever be emailed
to a real person — even with a Resend key configured.

## Loading it

```bash
cd backend
SPRING_PROFILES_ACTIVE=demo ./mvnw spring-boot:run      # with your usual DB_URL / JWT_SECRET
```

The log says `Demo data seeded: 3 companies, 22 vacancies, 24 applications`.
Afterwards run the backend normally (no profile); the data stays. Running with
`demo` again does nothing once the data is there.

To generate `pgvector` embeddings for all seeded `PUBLISHED` jobs and
`EXTRACTED` CVs on startup, run with `AI_EMBEDDING_BACKFILL=true` (and a valid
`GEMINI_API_KEY` when `AI_EMBEDDING_MODE=remote`, or `AI_EMBEDDING_MODE=stub`
for local fake vectors).

Dates are spread over the past ten weeks, and every deadline is in the future
relative to the day you seed, so seed close to the presentation.

To start again, drop the database volume (`docker compose down -v` in `infra/`)
and seed again. That deletes **everything** in the local database, not only the
demo data — take a `pg_dump` first if anything else in it matters.

## Logins

### Lumora Technologies — cloud banking software (Information Technology, Finance & Banking)

| Who | Role | Email | Good for showing |
| --- | --- | --- | --- |
| Dilini Wickramasinghe | Owner | `dilini.wickramasinghe@lumora.test` | Everything: team, roles and audit trail, company profile, settings |
| Kasun Perera | Recruiter | `kasun.perera@lumora.test` | All 11 vacancies (`Senior Backend Engineer` has weighted `idealMatching` criteria; includes `Intern - DevOps`) |
| Shanaya Fernando | Recruiter | `shanaya.fernando@lumora.test` | Was promoted from Interviewer — visible in the role audit |
| Arjun Selvaraj | Interviewer | `arjun.selvaraj@lumora.test` | Sees only the 4 vacancies he is hiring manager of |
| Nimesha Jayasuriya | Interviewer | `nimesha.jayasuriya@lumora.test` | On two hiring teams, hiring manager of two more |
| Fathima Rizvi | Hiring Coordinator *(custom)* | `fathima.rizvi@lumora.test` | Company-defined role: team + interview scheduling, no vacancy editing |
| Tharindu Bandara | Junior Recruiter *(custom)* | `tharindu.bandara@lumora.test` | Can manage vacancies but sees only his own draft |
| Ishara Gunawardena | Interviewer | — | Invitation pending: shows on the team screen, cannot sign in yet |

Vacancies (11): `Senior Backend Engineer`, `Frontend Engineer (React)`, `DevOps Engineer`, `QA Automation Engineer`, `Product Designer (UI/UX)`, `Intern - DevOps`, `Data Analyst – Fintech` (published); `Engineering Manager`, `Business Analyst` (draft); `Technical Writer` (closed); `Mobile Developer (Flutter)` (archived).

### Serendib Cloud Labs — cloud platform & security (Information Technology, Education)

Blind screening is switched on for this company. Existing `.test` email addresses are preserved for convenience.

| Who | Role | Email | Good for showing |
| --- | --- | --- | --- |
| Ruwan Abeysekera | Owner | `ruwan.abeysekera@serendibhealth.test` | Separate IT workspace with blind screening |
| Priyanka Nadarajah | Recruiter | `priyanka.nadarajah@serendibhealth.test` | SRE, Cloud Security, Support, and Systems vacancies |
| Hashan Weerasekara | Interviewer | `hashan.weerasekara@serendibhealth.test` | Hiring manager of the SRE vacancy |
| Malini Rodrigo | Architecture Panel *(custom)* | `malini.rodrigo@serendibhealth.test` | Sees applicants and conducts interviews only |

Vacancies (6): `Site Reliability Engineer (SRE)`, `Cloud Security Architect`, `Developer Advocate – Cloud`, `Platform Support Engineer` (published); `Database Reliability Engineer` (draft); `Junior Systems Administrator` (closed).

### Harbourline Digital — e-commerce platforms & APIs (Information Technology, Retail & E-commerce)

| Who | Role | Email | Good for showing |
| --- | --- | --- | --- |
| Imran Marikar | Owner | `imran.marikar@harbourline.test` | Third IT workspace |
| Chamari Dissanayake | Recruiter | `chamari.dissanayake@harbourline.test` | Six-day schedules, hourly temporary QA role |
| Roshan de Silva | Interviewer | `roshan.desilva@harbourline.test` | Hiring manager of two engineering vacancies |

Vacancies (5): `Full-Stack Engineer (Node.js & React)`, `API Platform Engineering Lead`, `E-commerce API Engineer`, `Technical QA & Release Support` (published); `Data Platform Engineer` (draft).

### IT Candidates

| Who | Email | Profile | Applications |
| --- | --- | --- | --- |
| Ashan Gunasekara | `ashan.gunasekara@mail.test` | Senior Backend (Java/Spring Boot/PostgreSQL/Kafka, 6 yrs) | Backend, API Platform Lead |
| Mohamed Aadhil | `mohamed.aadhil@mail.test` | Senior DevOps & Cloud (AWS/K8s/Terraform/Jenkins, 5 yrs) | DevOps, SRE |
| Tharushi Perera | `tharushi.perera@mail.test` | Senior Frontend (React/TS/Next.js/Playwright, 5 yrs) | Frontend, QA Automation |
| Kavindya Silva | `kavindya.silva@mail.test` | Product Designer (UI/UX, Figma, Design Systems, 4 yrs) | Product Designer |
| Shalini Ramanathan | `shalini.ramanathan@mail.test` | Technical Writer (OpenAPI/Markdown/Docs-as-Code, 4 yrs) | Technical Writer, Developer Advocate, Full-Stack |
| Nuwan Jayawardena | `nuwan.jayawardena@mail.test` | Cloud/DevOps Undergraduate Intern (Docker/AWS/Terraform basics) | Intern - DevOps, SRE, Platform Support |
| Sachini Dias | `sachini.dias@mail.test` | Full-Stack Undergraduate Intern (React/Node.js/MongoDB/Docker basics) | Intern - DevOps, Frontend, Backend |
| Dinesh Kumar Rajendran | `dinesh.rajendran@mail.test` | Full-Stack Engineer (Node.js/NestJS/React/PostgreSQL/Redis, 5 yrs) | Full-Stack, E-commerce API, Backend |
| Hiruni Wijesinghe | `hiruni.wijesinghe@mail.test` | QA Automation Engineer (Selenium/Cypress/REST Assured, 3 yrs) | QA Automation, Technical QA Support |
| Yohan Fernando | `yohan.fernando@mail.test` | Data Analyst & BI (SQL/Python/dbt/Power BI, 4 yrs) | Data Analyst – Fintech, Junior SysAdmin |

### The workspace picker

`sanduni.karunaratne@talentconsult.test` (Principal Cloud Security Architect) is a
Recruiter at Serendib Cloud Labs, an Interviewer at Harbourline Digital, and a
candidate — all with the same password. Signing in without a workspace answers
`409 WORKSPACE_SELECTION_REQUIRED` listing the three accounts;
`POST /api/v1/auth/login/select` signs in to the chosen one.

## A ten-minute walkthrough

1. **Public board, signed out.** 15 live IT jobs from three tech companies.
   Filter by *Remote*, by *Contract*, by salary, or by industry.
2. **Candidate** — Ashan: his backend applications and CV download.
3. **Owner** — Dilini: team (including pending invite), custom roles, audit
   trail, company profile, and settings.
4. **Recruiter** — Kasun: `Senior Backend Engineer` and `Intern - DevOps`
   live `pgvector` scores comparing strong, adjacent, and mismatched IT CVs.
5. **Interviewer** — Arjun: only the four vacancies he works on; any other
   vacancy is "not found".
6. **Second company** — Ruwan at Serendib Cloud Labs: separate IT workspace
   with blind screening enabled.
