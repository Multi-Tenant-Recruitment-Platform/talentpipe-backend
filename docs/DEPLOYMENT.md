# Running and deploying TalentPipe

You can run TalentPipe locally with Docker, or in production and staging on AWS. The AWS setup is in `infra/terraform` and gets deployed from GitHub Actions. The reasons behind the production setup are in [ADR-16](DECISIONS.md#adr-16--production-runs-on-aws-behind-one-cloudfront-distribution).

## Local

You need Docker Desktop. For the full stack you also need `talentpipe-frontend` cloned next to this repo (or set `FRONTEND_DIR` to wherever you cloned it):

```
GitHub/
  talentpipe-backend/
  talentpipe-frontend/
```

Run the commands from `infra/`. Copy `.env.example` to `.env` if you want to change any defaults.

| What you want | Command | Open |
|---|---|---|
| Just the database (run the API from your IDE or `mvnw`) | `docker compose up -d postgres` | see the README |
| Database and API | `docker compose up -d --build` | http://localhost:8080/api/v1 |
| Everything, frontend included | `docker compose --profile full up -d --build` | http://localhost:5173 |

In the full stack the frontend's nginx serves the app and proxies `/api` to the backend, so it works the same way as production behind CloudFront. Email runs in console mode, so verification, invite and reset links show up in the backend log.

```bash
docker compose logs -f backend          # API log, including the emailed links
docker compose ps                       # container health
docker compose --profile full down      # stop (add -v to wipe the data too)
```

### Backend image

`backend/Dockerfile` builds from source, so you don't need a JDK installed.

- Two stages. The final image only has the JRE and the app, split into layers so a release usually only changes the top one.
- It runs as a non-root user (uid 10001) and can't modify its own files.
- The Docker health check calls `/actuator/health/liveness`.
- The heap gets 75% of the container's memory. On `OutOfMemoryError` the JVM exits and the container gets replaced.
- On `SIGTERM` it stops taking new requests and gives the ones in progress up to 20s to finish.

### AI sidecar image

`ai-service/Dockerfile` builds the FastAPI sidecar from `ai-service/`: Python 3.12 slim, non-root, `requirements.txt` installed at build time, `/health` health check. It is not published on a host port in the Compose stack; the backend reaches it at `http://ai-service:8000` (or at `http://127.0.0.1:8000` in the AWS task where it runs as a sidecar).

### Health endpoints

- `/actuator/health/liveness` checks that the process is up, nothing external. Docker and ECS use it.
- `/actuator/health/readiness` checks that the app can serve requests, including the database. The load balancer uses it.
- The AI sidecar's `/health` on port 8000 checks that the FastAPI process is up. Docker Compose depends on it, and in ECS the task's container health check and the backend's `dependsOn: HEALTHY` wait for it.

Both backend probes work without a token and only return `UP` or `DOWN`. Nothing else under `/actuator` is exposed. In production and staging CloudFront only forwards `/api/*`, so they aren't public anyway.

## Production on AWS

### Architecture

```
                      viewers (HTTPS only)
                              |
                 +------------v-------------+
                 |  CloudFront (global)     |   TLS, HTTP/2 and 3, security headers
                 |                          |
                 |  /api/*   ---------------+--> VPC origin ----+
                 |  /media/* --> S3 media   |   (logos, covers, |   (CVs stay private)
                 |  /*       --> S3 SPA     |    photos only)   |
                 +--------------------------+                   |
                                                                |
  VPC 10.40.0.0/16, 2 Availability Zones                        |
  +-------------------------------------------------------------|-----+
  |  public subnets:  NAT gateway (outbound only)               |     |
  |                                                             v     |
  |  app subnets:     internal load balancer --> ECS Fargate tasks    |
  |                   (no public address)        backend + AI sidecar |
  |                                              (2-4 tasks)          |
  |                                                     |             |
  |  data subnets:    RDS PostgreSQL 15 <---------------+             |
  |                   (no route out of the VPC)                       |
  +-------------------------------------------------------------------+

  S3 media (public logos, covers, photos only; gateway endpoint)
  Secrets Manager: DB password, JWT key, Resend key, Gemini key
  ECR: backend and ai-service images
  CloudWatch: logs, alarms -> SNS -> email             GitHub Actions: OIDC deploy roles
```

CloudFront is the only public part. The load balancer is internal and CloudFront reaches it through a VPC origin. The tasks and the database have no public IPs, and the database subnets have no route out of the VPC. Each security group only lets in traffic from the layer in front of it.

Each Fargate task runs the backend and the FastAPI AI sidecar (`ai-service`), which share the task's loopback network: the backend calls `http://127.0.0.1:8000`, and the sidecar has no port exposed outside the task. ECS starts the backend only after the AI sidecar's `/health` check passes, and restarts the task if either container becomes unhealthy. The sidecar extracts CV text and generates Gemini embeddings for CVs and published jobs (with prompt-injection and PII safeguards); the backend reaches it through `AI_SERVICE_URL`. Both containers use read-only root filesystems and write only to the task's `/tmp` volume.

### What Terraform creates

| File | What's in it |
|---|---|
| `network.tf` | VPC, public/app/data subnets in 2 AZs, NAT gateway, S3 gateway endpoint, flow logs for rejected traffic |
| `security_groups.tf` | CloudFront to load balancer :80, to tasks :8080, to database :5432 |
| `alb.tf` | internal load balancer, target group checking `/actuator/health/readiness` |
| `ecs.tf` | cluster, task definition (backend + AI sidecar), service (rolling deploys with rollback), CPU autoscaling between 2 and 4 tasks |
| `rds.tf` | PostgreSQL 15 with pgvector, encrypted, TLS only, 7 days of backups, deletion protection |
| `s3.tf` | private SPA and media buckets (no public access, TLS only, versioned) |
| `cloudfront.tf` | the distribution, its three functions (`functions/`), the VPC origin and origin access control |
| `secrets.tf` | Secrets Manager entries. DB password and JWT key are generated during apply and never saved in the state; Resend and Gemini keys are created empty and filled by hand |
| `ecr.tf` | image repos for the backend and AI sidecar with immutable tags and scan on push; keeps the last 30 images of each |
| `iam.tf` | task roles, and the GitHub OIDC deploy roles for both repos |
| `monitoring.tf` | alarms for API 5xx, unhealthy tasks, p95 latency, task memory, database CPU and storage |

### Cost

Roughly US$115-150 a month at low traffic in `ap-south-1` with the defaults. That's an estimate, so check the [AWS Pricing Calculator](https://calculator.aws/) before relying on it.

Most of it is the NAT gateway (about 35%), Fargate (about 25%, two 0.5 vCPU / 2 GiB tasks on Graviton, shared by the backend and the AI sidecar), the load balancer (about 20%) and RDS (about 15%, `db.t4g.micro` with 20 GiB). CloudFront, Secrets Manager, CloudWatch and S3 make up the rest and grow with traffic.

The settings that change the bill the most are `db_multi_az` (adds a standby database, roughly doubling its cost; **on by default for production**, off in `staging.tfvars.example`), `single_nat_gateway = false` (one NAT gateway per AZ), `backend_min_count` (staging uses one task) and `backend_memory` (the backend and its AI sidecar share it; 2048 MiB is the default). With the standby enabled, budget roughly an extra 15-25 USD/month on `db.t4g.micro`.

### First-time setup

You'll need an AWS account with admin credentials set up in the AWS CLI, Terraform 1.11 or newer (or just Docker, see [Checks](#checks)), and admin access to both GitHub repos.

**1. Create the Terraform state bucket.** Only once per account.

```bash
cd infra/terraform/bootstrap
terraform init
terraform apply
terraform output -raw backend_config > ../backend.hcl
```

**2. Create the environment.** This takes 20-30 minutes, mostly waiting on CloudFront and the VPC origin.

```bash
cd infra/terraform
cp prod.tfvars.example prod.tfvars        # set alarm_email, and your domain if you have one
terraform init -backend-config=backend.hcl
terraform plan -var-file=prod.tfvars -out=prod.tfplan
terraform apply prod.tfplan
terraform output
```

The ECS tasks keep failing until the first image is deployed in step 4. That's expected.

Before that first deploy, put the two hand-managed secrets in Secrets Manager. The AI sidecar needs the Gemini key to generate CV and job embeddings (the backend waits for the sidecar's health check), and real email needs the Resend key and `email_enabled = true`:

```bash
aws secretsmanager put-secret-value \
  --secret-id talentpipe/prod/gemini-api-key \
  --secret-string '<Gemini API key>'
aws secretsmanager put-secret-value \
  --secret-id talentpipe/prod/resend-api-key \
  --secret-string '<Resend API key>'
```

**3. Set up GitHub.** In both repos, create an environment called `production` (Settings > Environments). Restrict it to the `master` branch and **add required reviewers** — live releases must wait for a person to approve them. Create the `staging` environment separately (no production reviewers) for the staging stack.

Then add these repository variables (Settings > Secrets and variables > Actions > Variables). None of them are secret. AWS access goes through OIDC, so there are no AWS keys in GitHub. (Staging uses the same names on its own `staging` environment; see [Staging on AWS](#staging-on-aws).)

| Repo | Variable | `terraform output` |
|---|---|---|
| both | `AWS_REGION` | `aws_region` |
| both | `SITE_URL` | `site_url` |
| talentpipe-backend | `AWS_DEPLOY_ROLE_ARN` | `backend_deploy_role_arn` |
| talentpipe-backend | `ECR_REPOSITORY_URL` | `ecr_repository_url` |
| talentpipe-backend | `ECS_CLUSTER` | `ecs_cluster` |
| talentpipe-backend | `ECS_SERVICE` | `ecs_service` |
| talentpipe-backend | `ECS_TASK_FAMILY` | `ecs_task_family` |
| talentpipe-frontend | `AWS_DEPLOY_ROLE_ARN` | `frontend_deploy_role_arn` |
| talentpipe-frontend | `SPA_BUCKET` | `spa_bucket` |
| talentpipe-frontend | `CLOUDFRONT_DISTRIBUTION_ID` | `cloudfront_distribution_id` |

**4. First deploy.** In each repo go to Actions, pick `backend-deploy` / `frontend-deploy` and run it on `master`. After that every push to `master` starts the release pipeline. Each production workflow first calls the reusable staging workflow for the exact commit: it tests the backend/SPA, builds and rolls out the backend and AI sidecar (or uploads the SPA), and smoke-tests staging. Only if that staging release succeeds does the production job start, and it waits for the `production` environment's required reviewer approval before touching production. A failed staging release stops the live release automatically. The deploy workflows run these checks themselves before shipping anything because CI also runs for pull requests from forks, and the deploy should only run code that's in the repo.

**5. Check the client IP.** The login rate limit is per IP, and it takes the IP from the `X-Viewer-Ip` header that a CloudFront function adds (`functions/viewer-ip.js`). To check it works, try to sign in 11 times within a minute with an email that has no account. The 11th attempt should get a 429. Then look at the log:

```bash
aws logs tail /ecs/talentpipe-prod/backend --since 10m | grep "Rate limit"
```

It should show your public IP. If it shows a `10.40.x.x` address, everyone is sharing one limit, so check that the `/api/*` behaviour still uses the AllViewerExceptHostHeader origin request policy.

### Custom domain and certificate

1. Request and validate an ACM certificate in **us-east-1** for the name(s) (e.g. `app.example.com`); CloudFront only uses certificates from that region:

   ```bash
   aws acm request-certificate --region us-east-1 \
     --domain-name app.example.com --validation-method DNS
   aws acm describe-certificate --region us-east-1 \
     --certificate-arn <certificate-arn> \
     --query 'Certificate.DomainValidationOptions[0].ResourceRecord'
   # Create the returned CNAME in Route 53 (or your DNS provider), then:
   aws acm wait certificate-validated --region us-east-1 --certificate-arn <certificate-arn>
   ```

2. Set `domain_aliases = ["app.example.com"]` and `acm_certificate_arn` in `prod.tfvars` (and `staging.tfvars` if staging has a domain), then apply. If the zone is hosted in Route 53 of the same account, also set `route53_zone_id`: Terraform creates the A and AAAA alias records to CloudFront automatically. Without `route53_zone_id`, create a CNAME/alias to `terraform output -raw cloudfront_domain_name`.
3. Update `SITE_URL` in both repos' production/staging environments and redeploy the backend. Email links and allowed origins use the first alias. The same steps run for staging with a separate `staging.example.com` name and its own certificate, so staging HTTPS is verified before promoting to production.

### Email

By default email is in console mode: links go to the log and nothing gets sent. To send real email through Resend, add the key:

```bash
aws secretsmanager put-secret-value \
  --secret-id talentpipe/prod/resend-api-key \
  --secret-string 're_...'
```

Then set `email_enabled = true` and a `mail_from` address on a domain you've verified in Resend (the sandbox sender only delivers to the Resend account owner). Apply, then redeploy the backend. The key itself never goes through Terraform.

### Staging on AWS

Staging is a second, independent stack of the same Terraform root. Setting `environment = "staging"` and `github_environment = "staging"` gives every resource the `talentpipe-staging` name prefix, its own state key (`staging/terraform.tfstate`), its own database and buckets, and its own GitHub OIDC roles that only trust the `staging` GitHub environment. Both stacks can live in the same AWS account.

**1. Create the stack.**

```bash
cd infra/terraform
cp staging.tfvars.example staging.tfvars             # set alarm_email, optional domain, email_enabled
cp backend.staging.hcl.example backend.staging.hcl   # same state bucket as prod, different key
# edit backend.staging.hcl with the account id from bootstrap
terraform init -backend-config=backend.staging.hcl
terraform plan -var-file=staging.tfvars -out=staging.tfplan
terraform apply staging.tfplan
terraform output
```

`staging.tfvars.example` keeps staging small (`backend_min_count = 1`, autoscaling to two, `db_multi_az = false`) and leaves `email_enabled` off by default. Its optional custom domain and certificate should use a separate staging name (e.g. `staging.example.com`) so HTTPS is exercised before production. Never put an API key, password or token in `staging.tfvars`; the database password and JWT key are generated during apply, and the third-party keys go in Secrets Manager.

**2. Put the secrets in Secrets Manager.**

```bash
aws secretsmanager put-secret-value \
  --secret-id talentpipe/staging/gemini-api-key \
  --secret-string '<Gemini API key>'
aws secretsmanager put-secret-value \
  --secret-id talentpipe/staging/resend-api-key \
  --secret-string '<Resend API key>'
```

The AI sidecar reads the Gemini key to generate embeddings, so set it before the first deploy. Put the Resend key in only when real email is wanted, then set `email_enabled = true`, a verified `mail_from`, and apply again. For live staging email tests the recipient must be reachable from the Resend account: either use the account owner's address with the sandbox sender, or verify a domain in Resend and use an address on that domain.

**3. Set up the GitHub `staging` environment.** In both repositories create an environment called `staging` (Settings > Environments) and add the variables from the staging `terraform output` there — not as repository-level production values. Environment variables take precedence over repository variables, so the staging workflows read the staging resources. Use the same names as production (`AWS_REGION`, `SITE_URL`, `AWS_DEPLOY_ROLE_ARN`, `ECR_REPOSITORY_URL`, `ECS_CLUSTER`, `ECS_SERVICE`, `ECS_TASK_FAMILY`, plus `SPA_BUCKET` and `CLOUDFRONT_DISTRIBUTION_ID` in the frontend repo). No AWS credentials are stored in GitHub; the staging roles trust OIDC tokens from the `staging` environment only.

**4. Deploy.**

- **Backend and AI sidecar:** push to the `staging` branch, or run `.github/workflows/deploy-staging.yml` (`backend-deploy-staging`) by hand with any commit, tag or branch (the manual default is `development`). It runs the backend tests, builds the backend and AI sidecar images tagged with the commit SHA, registers a task definition with both images, rolls out, verifies both containers are healthy, and smoke-tests `/api/v1/public/jobs` through CloudFront.
- **Frontend:** in `talentpipe-frontend`, push to its `staging` branch or run `frontend-deploy-staging` by hand. It builds and tests the SPA, syncs it to the staging bucket, invalidates CloudFront and smoke-tests a deep link.
- **Production promotion:** a push to `master` (or manual `backend-deploy` / `frontend-deploy` run) calls these staging workflows first for that commit. Only after the staging run succeeds does the production job request approval from the reviewers configured on the `production` GitHub environment; a failed staging release stops the live release. Configure required reviewers on `production` in both repositories (Settings > Environments > production) before the first live release.

The first deploy must wait for the Terraform apply and the Gemini secret; without the secret the sidecar is healthy but cannot generate match scores.

**5. Verify live staging.**

- **Backend and AI service healthy:** `backend-deploy-staging` fails unless every running task has both `backend` and `ai-service` containers `RUNNING` and `HEALTHY`. To check by hand:

  ```bash
  aws ecs describe-services --cluster talentpipe-staging --services backend \
    --query 'services[0].{desired:desiredCount,running:runningCount,rollout:deployments[0].rolloutState}'
  aws logs tail /ecs/talentpipe-staging/ai-service --since 10m
  ```

- **Database migrations:** each task runs Flyway on startup and the rollout only completes if they succeed. Confirm the applied versions in the log or in the database:

  ```bash
  aws logs tail /ecs/talentpipe-staging/backend --since 30m | grep -i flyway
  ```

  In the RDS Query Editor (or from inside the VPC) check that every migration shipped in the release has a successful row:

  ```sql
  SELECT installed_rank, version, description, success
  FROM flyway_schema_history
  ORDER BY installed_rank DESC
  LIMIT 10;
  ```

  A fresh staging stack applies the full migration chain through V39, including V31 (`auto advanced applicants at interview`), V32 (`interview scorecards`), V33 (`application rejected notification type`), V34 (`cv and job embeddings`), V35 (`drop application_scores`), V36 (`interviews`), V37 (`interview feedback`), and V39 (`application_match_scores`); every migration in `backend/src/main/resources/db/migration` must appear in the table with `success = true`. Note: if `V38` (`feature/cv-extraction-accuracy`) merges after `V39`, renumber `V38` to `V40` or set `FLYWAY_OUT_OF_ORDER=true`.

- **Hybrid match score backfill (automatic on startup):** `ApplicationMatchScoreBackfill` runs on every startup (no `AI_EMBEDDING_BACKFILL` flag and no embedding client needed; zero AI calls) and fills missing or outdated `application_match_scores` rows in batches of `200` until none are left. After deploy, confirm in logs (`Hybrid match score backfill completed: ...`) and check:

  ```sql
  SELECT count(*) FROM application_match_scores;
  ```

- **Match scores saved as embeddings:** with the Gemini key in place, publish a vacancy and upload or apply with a CV using a real candidate account. Wait a few seconds, then check RDS (as the database owner, since `job_embeddings` has tenant RLS):

  ```sql
  SELECT cv_id, model_version FROM cv_embeddings ORDER BY updated_at DESC LIMIT 5;
  SELECT job_id, model_version FROM job_embeddings ORDER BY updated_at DESC LIMIT 5;
  ```

  Both should have rows with `gemini-embedding-001`. As a recruiter, `GET /api/v1/jobs/{jobId}/cv-matches` or an applicant's `GET /api/v1/applications/{applicationId}/review` should return a numeric match score rather than `PENDING`. The backend log records `Stored cv embedding` / `Stored job embedding`, and the AI sidecar log shows the `/api/v1/embed` requests.

- **Real rejection email:** with `email_enabled = true` and the Resend key in place, apply; submit and verify a real candidate application using an inbox you can read; then reject it from the Applicants screen or `PATCH /api/v1/applications/{applicationId}/status` with `{ "status": "REJECTED" }`. The candidate should receive exactly one email naming the vacancy, with no AI score and the job title HTML-escaped. A withdrawn application cannot be rejected and receives no email. The notification is queued only after the rejection commits; check `aws logs tail /ecs/talentpipe-staging/backend --since 10m`.

- **No secrets in files:** `git grep` the repo and the environment files; `staging.tfvars`, the workflows and the docs contain only placeholders. The API keys exist only in Secrets Manager, and GitHub holds environment variable values (resource names and URLs), never AWS keys.

### Backup, standby and restore drill

**Standby database decision:** production runs RDS with a Multi-AZ standby (`db_multi_az = true` is the default) so a zone failure fails over automatically; staging keeps `db_multi_az = false` in `staging.tfvars.example` to control cost. Both stacks keep automated backups (`db_backup_retention_days`, 7 days by default) and take a final snapshot on deletion.

**Restore a production backup into staging** (run when AWS access is available; the production and staging stacks are independent):

1. Find the snapshot to rehearse, e.g. the latest automated backup or take a manual one:

   ```bash
   aws rds describe-db-instance-automated-backups \
     --db-instance-identifier talentpipe-prod \
     --query 'DBInstanceAutomatedBackups[0].{id:DBInstanceAutomatedBackupArn,latest:LatestRestorableTime}'
   aws rds create-db-snapshot --db-instance-identifier talentpipe-prod \
     --db-snapshot-identifier talentpipe-prod-drill-$(date +%Y%m%d)
   ```

2. Restore the snapshot as a temporary instance inside the staging VPC (use the staging DB subnet group, security group and parameter group):

   ```bash
   aws rds restore-db-instance-from-db-snapshot \
     --db-instance-identifier talentpipe-staging-restore-$(date +%Y%m%d) \
     --db-snapshot-identifier <snapshot-id> \
     --db-instance-class db.t4g.micro \
     --db-subnet-group-name talentpipe-staging \
     --vpc-security-group-ids <staging-db-security-group-id> \
     --db-parameter-group-name talentpipe-staging-pg15 \
     --no-publicly-accessible --no-multi-az
   aws rds wait db-instance-available --db-instance-identifier <restored-id>
   ```

3. Record the restore start/end time, then verify completeness against the source row counts (run the same query on source and restored; results must match):

   ```sql
   SELECT table_name,
          (xpath('/row/c/text()', query_to_xml(format('select count(*) as c from %I.%I', table_schema, table_name), false, true, '')))[1]::text::bigint AS rows
   FROM information_schema.tables
   WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
   ORDER BY table_name;
   SELECT count(*) FILTER (WHERE success), max(version::int) FROM flyway_schema_history;
   ```

   Also compare `tenants`, `users`, `candidates`, `job_vacancies` and `applications` counts and confirm a known login and public job search work.

4. Point the staging backend at the restored instance (temporarily override `DB_URL` in the staging task definition, or swap the staging DB once verified), run the staging smoke tests and one application/CV download flow, then delete the temporary instance (`aws rds delete-db-instance --db-instance-identifier <restored-id> --skip-final-snapshot`) and restore the normal staging target. Remember to record the elapsed restore time and row-count comparison in the drill log.

**Local restore rehearsal record (2026-12-28):** PostgreSQL 15 (pgvector) container with all current migrations (V1-V35) and seeded data (`tenants=3`, `candidates=2`, `roles=5`), 32 tables. `pg_dump -Fc` backup was 131,745 bytes; restoring into a fresh PostgreSQL 15 container with `pg_restore --no-owner` took **1.14 s**; all 32 tables and every table's row count matched the source snapshot, including every seeded row. The live RDS snapshot restore into AWS staging is documented above and is the remaining cloud-side rehearsal once AWS credentials/stacks are available (local-only scope).

## Day to day

### Deploying and rolling back

- **Release:** merge to `master`. `backend-deploy` and `frontend-deploy` first run the reusable staging workflow for that exact commit (test, build, deploy to staging, smoke-test staging). Only on success does the production job become ready; it then waits for approval from the required reviewers on the `production` GitHub environment. If staging fails, production never starts.
- **Upgrading an existing stack:** apply Terraform before the deploy that needs a new task-definition setting, image repository or secret (this release adds the `ai-service` sidecar, its ECR repo and the Gemini key; populate the Gemini key first). The deploy workflow reads the newest task-definition revision in the family.
- **Redeploy** (for example after a Terraform change to the backend settings): run the deploy workflow on `master`.
- **Roll back:** run the deploy workflow with the last good commit SHA. The rollback commit also passes through staging first, then the production approval gate. Images are tagged by commit, so nothing gets rebuilt.
- **Staging:** direct pushes to the `staging` branch or manual runs of `backend-deploy-staging` / `frontend-deploy-staging` deploy staging only (no production approval needed).

The backend rollout replaces tasks one at a time, and each new task has to pass the readiness check first. If the new tasks never get healthy, ECS goes back to the previous version and the workflow fails. Both the backend and the AI sidecar are essential containers with health checks, so a task is only healthy when both are up.

### Migrations

Each task runs Flyway on startup, and a Postgres lock stops two tasks migrating at once. During a rollout the old and new versions both run against the new schema for a few minutes, so a migration must not break the previous release:

- Add a column or table in one release and start using it in the next.
- To rename or drop something, stop using it first and drop it in a later release.
- Don't edit a `V*.sql` that has already run. Production and staging both have `FLYWAY_REPAIR=false`, so a changed checksum stops the app from starting instead of being quietly accepted.

### Logs and alarms

```bash
aws logs tail /ecs/talentpipe-prod/backend --follow                 # backend app
aws logs tail /ecs/talentpipe-prod/ai-service --follow              # AI sidecar
aws logs tail /aws/rds/instance/talentpipe-prod/postgresql --follow # database (queries over 1s)
aws logs tail /vpc/talentpipe-prod/rejected                         # connections the network refused
```

Alarms go to the SNS topic `talentpipe-prod-alarms` (or `talentpipe-staging-alarms`). If you set `alarm_email`, AWS sends a confirmation email to that address first.

### Rotating secrets

Bump the version in `prod.tfvars` (or `staging.tfvars`), apply, then run `backend-deploy` (or `backend-deploy-staging`) so the tasks pick up the new value.

- `db_password_version` sets a new database password. RDS switches within a minute, and new DB connections from the old tasks fail after that, so deploy right away.
- `jwt_secret_version` sets a new JWT signing key. Access tokens signed with the old key stop working.
- The Resend and Gemini keys are not Terraform-managed: update them in Secrets Manager, then force a new deployment (or `aws ecs update-service --force-new-deployment`) so the tasks restart and read the new value.

### Getting a shell in a task

Set `enable_execute_command = true`, apply, then:

```bash
aws ecs execute-command --cluster talentpipe-prod --task <task-id> --container backend --interactive --command sh
```

Use `--container ai-service` (or `--cluster talentpipe-staging`) to inspect the sidecar or the staging stack.

### Tearing it down

1. Set `deletion_protection = false` and apply.
2. Empty both buckets, including old versions (`aws s3 rm s3://<bucket> --recursive` doesn't remove those).
3. Run `terraform destroy`. RDS takes a final snapshot called `<environment>-final` (for example `talentpipe-staging-final`) first. For staging, pass `-var-file=staging.tfvars` and the staging backend config.

## Checks

The `infra` job in CI runs these on every PR. None of them need an AWS account.

```bash
cd infra/terraform
terraform fmt -check -recursive
terraform init -backend=false && terraform validate
terraform test                                     # whole config against a mocked AWS provider
node --test functions/functions.test.js            # the CloudFront functions
trivy config --severity MEDIUM,HIGH,CRITICAL .     # security misconfigurations
hadolint ../../backend/Dockerfile
```

The Terraform tests (`tests/production.tftest.hcl`) check that nothing besides CloudFront is reachable from the internet, the database is private and only accepts TLS, no secret is a plain environment variable, CVs can't be read through CloudFront, the API is never cached, everything is HTTPS only, the AI sidecar is essential and healthy before the backend starts, and only each repo's `production` environment can deploy production and only its `staging` environment can deploy staging.

If you don't have Terraform installed, run it through Docker:

```bash
docker run --rm -v "$PWD:/w" -w /w hashicorp/terraform:1.17.2 test
```

On the app side, `DeploymentReadinessIntegrationTest` and `SecurityConfigWebTest` cover the health endpoints, and check that the login rate limit counts by the IP from CloudFront and ignores a forged `X-Forwarded-For`.
