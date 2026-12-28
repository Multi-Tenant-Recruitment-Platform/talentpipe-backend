# TalentPipe Operations Runbook

For architecture see [ARCHITECTURE.md](ARCHITECTURE.md); for first-time AWS
setup see [DEPLOYMENT.md](DEPLOYMENT.md). This runbook is the day-2 guide for
deploying, rolling back, restoring backups, answering alarms and controlling
monthly cost.

## 1. Environments and access

| Environment | Purpose | Deploy trigger | GitHub environment |
|---|---|---|---|
| Local | Developer machine | `docker compose --profile full up -d --build` | — |
| Staging (`talentpipe-staging`) | Release gate and restore drill target | push to `staging` branch, manual `*-deploy-staging`, or the production workflow's staging job | `staging` |
| Production (`talentpipe-prod`) | Live client system | push to `master` / manual `*-deploy` **only after** staging succeeds and a reviewer approves | `production` (required reviewers) |

AWS access is OIDC-only from GitHub; no long-lived AWS keys live in GitHub.
Operators use their own AWS CLI SSO/role credentials or the AWS console.

Repository variables per GitHub environment (from `terraform output`):

- Both repos: `AWS_REGION`, `SITE_URL`
- Backend: `AWS_DEPLOY_ROLE_ARN`, `ECR_REPOSITORY_URL`, `ECS_CLUSTER`,
  `ECS_SERVICE`, `ECS_TASK_FAMILY`
- Frontend: `AWS_DEPLOY_ROLE_ARN`, `SPA_BUCKET`, `CLOUDFRONT_DISTRIBUTION_ID`

## 2. Deploy and roll back

### Release (master)

1. Merge the reviewed PR to `master`.
2. Both `backend-deploy` and `frontend-deploy` first run the reusable staging
   workflow for that exact commit: tests, build images/SPA, deploy to staging,
   verify backend + AI sidecar health, smoke-test staging. If this fails, the
   production job never starts.
3. The production job waits for approval from the required reviewers on the
   `production` GitHub environment. Approve only after the staging run is green.
4. Watch the rollout: ECS waits for new tasks to be healthy (circuit breaker
   rolls back automatically on failure) and smoke tests the public API/SPA.
5. Confirm `GET <SITE_URL>/api/v1/public/jobs` returns 200 and the SPA loads.

### Hotfix or staging-only deploy

- Push to the `staging` branch (or run `backend-deploy-staging` /
  `frontend-deploy-staging` with a ref) for an immediate staging deploy. This
  never touches production.
- Production always uses the same workflow: stage first, approve second.

### Rollback

1. Prefer the last good commit: Actions → `backend-deploy` (or
   `frontend-deploy`) → Run workflow with `ref = <last good commit SHA>`.
2. That commit is re-deployed to staging first (tests/build reuse immutable
   image tags or rebuild from the commit if absent), then approve production.
3. If a migration is involved, remember Flyway migrations are forward-only and
   must remain compatible with the previous release; otherwise restore a backup
   into staging/production as in section 3 and roll out the matching app commit.
4. If only a task definition change (e.g. Terraform settings) needs reverting,
   run the deploy workflow; it reads the latest task definition revision and
   pushes the same app image with the current Terraform settings. For an
   emergency, `aws ecs update-service --cluster <cluster> --service backend
   --task-definition <previous-family:revision> --force-new-deployment` and
   then let the deploy workflow reconcile.

### Secrets and Terraform changes

- Apply Terraform before deploying a release that needs a new task-definition
  setting, ECR repo or secret. Apply production and staging stacks separately
  with their own `.tfvars`/backend config.
- Rotate DB/JWT versions via `db_password_version` / `jwt_secret_version` and
  apply + deploy immediately. Update Resend/Gemini keys in Secrets Manager,
  then force a new ECS deployment so tasks restart with the new secret.
- Never edit an applied `V*.sql`: `FLYWAY_REPAIR` defaults to `false` and live
  environments keep it off so checksum drift fails startup.

## 3. Backup and restore

Production RDS has automated backups (retention configurable, default 7 days)
and a final snapshot on deletion. Staging has its own database, so a production
backup can be rehearsed there safely.

### Restore a backup into staging

1. Find a snapshot/automated backup:

   ```bash
   aws rds describe-db-instance-automated-backups \
     --db-instance-identifier talentpipe-prod \
     --query 'DBInstanceAutomatedBackups[0].{arn:DBInstanceAutomatedBackupArn,latest:LatestRestorableTime}'
   aws rds create-db-snapshot --db-instance-identifier talentpipe-prod \
     --db-snapshot-identifier talentpipe-prod-drill-$(date +%Y%m%d)
   ```

2. Restore into a temporary instance in the staging VPC (get the staging subnet
   group, DB security group and parameter group from Terraform/console):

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

3. Record the start/end time and verify row counts match the source:

   ```sql
   SELECT table_name,
          (xpath('/row/c/text()', query_to_xml(format('select count(*) as c from %I.%I', table_schema, table_name), false, true, '')))[1]::text::bigint AS rows
   FROM information_schema.tables
   WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
   ORDER BY table_name;
   SELECT count(*) FILTER (WHERE success), max(version::int) FROM flyway_schema_history;
   ```

4. Point the staging backend at the restored instance (temporary `DB_URL`
   override in the staging task definition), run smoke tests and an
   application/CV download flow, then delete the temporary instance
   (`aws rds delete-db-instance --db-instance-identifier <restored-id>
   --skip-final-snapshot`) and restore normal staging.

### Restore rehearsal record

- **Local rehearsal — 2026-12-28:** PostgreSQL 15 (`pgvector/pgvector:pg15`)
  source with migrations V1–V35 and seeded data (32 tables; 3 tenants,
  2 candidates, 5 roles). `pg_dump -Fc` backup: 131,745 bytes. Restored into a
  fresh PostgreSQL 15 container with `pg_restore --no-owner`: **1.14 s**. All
  32 tables present; every table's row count matched the source snapshot;
  seeded tenants/candidates/roles all present. The live RDS snapshot restore
  into AWS staging uses the procedure above and should be recorded here once
  AWS access is available (local-only delivery scope).

## 4. Answering alarms

Alarms publish to `<project>-<environment>-alarms` SNS topic; subscribe
`alarm_email` to receive them. First check the alarm state and recent logs:

```bash
aws cloudwatch describe-alarms --state-value ALARM --alarm-name-prefix talentpipe-prod
aws logs tail /ecs/talentpipe-prod/backend --since 15m
aws logs tail /ecs/talentpipe-prod/ai-service --since 15m
```

| Alarm | Meaning | First response |
|---|---|---|
| `*-api-5xx` (>10 target 5xx in 5m) | Backend errors reaching clients | Check backend log for exception correlation id; check DB/readiness; if caused by new release, roll back to previous commit (section 2). |
| `*-api-unhealthy-tasks` (unhealthy >0 for 3m) | At least one task fails readiness | Check `aws ecs describe-services` deployment events and backend/AI logs; confirm RDS reachable; ECS replaces failing tasks/rolls back failed deployment. |
| `*-api-latency-p95` (p95 >2s for 10m) | API slow | Check DB slow query log, ALB target metrics, ECS memory/CPU, AI sidecar logs; scale `backend_min_count`/`backend_max_count` if load-related; investigate N+1/heavy query regressions. |
| `*-backend-memory` (>90% for 10m) | Memory pressure in task (JVM + AI sidecar share memory) | Check heap/OOM logs; increase `backend_memory` or investigate leak; restart task via `--force-new-deployment` only after capturing logs. |
| `*-db-cpu` (>80% for 15m) | Database CPU saturated | Inspect RDS Performance Insights/`pg_stat_activity` for slow or stuck queries, check recent deploys; scale instance class or optimize query. |
| `*-db-free-storage` (<2 GiB) | Storage nearly full | RDS autoscaling should have expanded; check `allocated_storage` and `max_allocated_storage`, raise `db_max_allocated_storage` and apply; inspect table/index growth. |
| AI sidecar / AI failure alarms (when configured) | CV extraction/embedding failing | Check `ai-service` log and health endpoint on the task; verify `GEMINI_API_KEY` in Secrets Manager and Gemini quota; failed extraction is retried/visible in status and can be re-run by re-uploading or `AI_EMBEDDING_BACKFILL=true` on a controlled redeploy. |
| Email failure alarms (when configured) | Resend delivery failures | Check backend log for Resend non-2xx and `MAIL_FROM` verification in Resend; live environments require `RESEND_API_KEY`. Failed notifications can be retried from logs/queue once the key/domain is fixed. |
| Stuck applications / screening alarms (when configured) | Applications stuck in `PENDING_SCREENING` or extraction `PENDING` for too long | Check `cv_extraction_status`, AI logs and worker/backfill; restart sidecar or rerun extraction/backfill; verify application state via `/applications/{id}/review`. |

Additional checks:

- **Health probes**: `/actuator/health/liveness` (process) and
  `/actuator/health/readiness` (database) return only `status`; CloudFront does
  not expose `/actuator/*` publicly.
- **AI/email failures manually**: search logs for `extraction failed`,
  `Embedding`, `Resend`, `mail`; `aws logs tail` above.
- **WAF blocks**: check AWS WAF sampled requests/metrics for `talentpipe-prod-cloudfront-waf`;
  update managed rule overrides or `waf_rate_limit` only with evidence of false
  positives (do not disable the common/SQLi/IP reputation groups).

## 5. Security and access operations

- **Platform admin**: `SUPER_ADMIN` can list/suspend/reactivate companies via
  `/api/v1/platform/companies` or the `/platform` page; every action requires a
  recorded reason and is written to `company_suspension_log`.
- **Suspension**: immediate — staff login/refresh/existing tokens blocked and
  public jobs/profile hidden. Reactivate restores everything with no data loss.
- **Candidate data**: exported/backup copies contain personal data; keep
  RDS/S3 encrypted, restrict snapshot sharing, and use the retention/anonymisation
  procedures from the privacy decision when removing accounts.
- **WAF/rules**: keep managed groups enabled; review 403 spikes before overriding.

## 6. Monthly cost estimate

Low-traffic estimate in `ap-south-1` for production (USD, rounded; verify with
the AWS Pricing Calculator before budgeting):

| Item | Estimate / month |
|---|---|
| NAT gateway (1) + data processing | $35–40 |
| Application Load Balancer | $18–22 |
| ECS Fargate: 2 tasks × 0.5 vCPU / 2 GiB (backend + AI sidecar) | $35–45 |
| RDS PostgreSQL `db.t4g.micro`, 20 GiB gp3, **Multi-AZ standby**, backups | $30–40 |
| CloudFront + AWS WAF (managed rules + rate rule) | $8–15 |
| Route 53 hosted zone (if custom domain) + data transfer | $1–5 |
| S3, ECR, CloudWatch logs/alarms, Secrets Manager, SNS | $8–15 |
| **Total (production)** | **~$135–180** |

Staging with one smaller task and single-AZ RDS is roughly **$70–95/month**.
Biggest levers: `db_multi_az` (production keeps it on; removing it saves about
$15–25/month but loses automatic failover), `single_nat_gateway=false` (adds
about $35/month), and task count/size. CloudFront/S3 traffic grows with usage.

## 7. Runbook validation

Validated on 2026-12-28 against the repository:

- Local Docker Compose quick start and health endpoints (see DEPLOYMENT.md).
- Restore drill executed with real PostgreSQL 15 containers (record above).
- `terraform fmt`/`validate`/`test` and CloudFront function tests passed.
- GitHub deploy workflows validated with `actionlint` and YAML parsing;
  production workflows contain the staging gate, `needs: staging`, and the
  `production` environment approval boundary.
- Walkthrough checklist for a reviewer who did not write this runbook: follow
  sections 2–4 in a staging account, record timestamps/results, and update this
  section. Live AWS steps require the client AWS account, domain/certificate
  and secrets; they are intentionally deferred from local-only delivery.

### Local browser QA (S10-QA1.3)

On 2026-12-28 the combined Sprint 9/10 feature branches were exercised in real
Chrome (Playwright) against a local backend (`demo` profile, stub embeddings)
and the frontend production build served by `vite preview` with the strict SPA
CSP. All 12 smoke groups passed with **no CSP violations**, no uncaught page
errors and no 5xx responses:

- public job board, keyword search, job advert, and strict-CSP rendering;
- cookie auth: `refresh_token` is `HttpOnly; Secure; SameSite=Strict` scoped to
  `/api/v1/auth`, absent from `localStorage`, survives page reload via
  `POST /auth/refresh`, and is cleared by logout;
- candidate profile photo upload/storage and reload: rendered only through the
  authenticated `/candidates/me/photo` blob URL, with zero requests to the
  removed public candidate media route;
- platform admin `/platform`: company list, suspend and reactivate both require
  a reason and update status;
- recruiter dashboard, applicants list, review drawer, blob PDF CV iframe, and
  interview scheduling (`POST /interviews` → 201);
- multi-workspace login shows the workspace chooser (expected 409 from the
  login probe).

**Bug found and fixed:** React StrictMode's double startup effect fired two
parallel `POST /auth/refresh` calls; because refresh tokens rotate, the second
call spent an already-rotated cookie and signed the user out. Fixed by sharing a
single-flight `refreshSession()` between the 401 interceptor and AuthContext
startup restore (frontend commit `7fa5ca3`, PR #39), with a regression test for
concurrent calls.
