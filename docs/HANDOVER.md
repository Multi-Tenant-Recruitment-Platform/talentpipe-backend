# TalentPipe Handover and Access Register (S10-DOC1.3)

Purpose: transfer ownership and day-to-day access for every TalentPipe service
from the project team to the client, with no shared credentials and no personal
accounts left in the critical path. Keep this document updated as accounts,
domains or vaults change.

## 1. Handover scope and access inventory

| Service | What is handed over | Account / location | Handover action | Owner after handover |
|---|---|---|---|---|
| Source control | `Multi-Tenant-Recruitment-Platform/talentpipe-backend` and `talentpipe-frontend` | GitHub organization | Transfer or retain both repositories in the client organization; client org owners added; team members removed at final sign-off. Enable 2FA, secret scanning, Dependabot alerts and branch protection on `development`/`master`. | Client engineering lead |
| CI/CD | GitHub Actions workflows, `staging` and `production` environments, required reviewers | GitHub repository settings | Add client reviewers to `production`; keep `staging` separate; transfer repo/org variables (`AWS_REGION`, `SITE_URL`, deploy role ARNs, ECR/ECS/S3/CloudFront identifiers). Ensure no project-member PATs or SSH keys remain. | Client engineering lead |
| AWS account | VPC, ECR, ECS Fargate, ALB, RDS, S3, CloudFront, WAF, Secrets Manager, CloudWatch/SNS, Route 53 (if used) | AWS organization/account | Root account secured with hardware MFA and break-glass email under client control; client admins added to IAM Identity Center/SSO; project members removed. Confirm billing contact/payment method belongs to client. | Client AWS administrator |
| Domain and TLS | Domain registration, DNS zone, ACM certificate in `us-east-1` | Registrar + AWS Route 53/ACM | Registrar login transferred to client or registrar account email changed; DNS zone/registrar lock enabled; certificate auto-renewal verified; `domain_aliases`/`acm_certificate_arn`/`route53_zone_id` stored in client Terraform tfvars/vault, never in Git. | Client IT/domain owner |
| Transactional email | Resend account, verified sending domain, API key | Resend dashboard + AWS Secrets Manager `/talentpipe/<env>/resend-api-key` | Transfer Resend ownership to client workspace; verify SPF/DKIM/DMARC for the sending domain; rotate the API key and update Secrets Manager; redeploy backend so old key stops working. | Client operations |
| AI / embeddings | Google AI (Gemini) API key and billing project | Google AI Studio / Google Cloud project + Secrets Manager `/talentpipe/<env>/gemini-api-key` | Transfer Google Cloud project or create client-owned key; enable billing limits/alerts; rotate key in Secrets Manager; redeploy backend/AI sidecar; monitor usage. | Client operations |
| Database | RDS PostgreSQL 15 (prod + staging), backups, password, JWT signing secret | AWS Secrets Manager (`db-password`, `jwt`) and RDS | Rotate `db_password_version`/`jwt_secret_version` after handover and apply/redeploy; verify automated backups, Multi-AZ standby (prod), restore drill record in RUNBOOK.md; confirm snapshot access limited. | Client DBA/operations |
| Jira / project docs | Sprint boards, issues, decision records, API/deployment/runbook docs | Jira instance/project + repository `docs/` | Client Jira admin/owner added; project team accounts removed or downgraded; documentation location noted (repo links below). | Client project lead |
| Observability | CloudWatch log groups, metric alarms, SNS alarm topic/email subscription | AWS CloudWatch/SNS | Replace project alarm email with client on-call distribution; confirm test notification; document escalation in RUNBOOK.md. | Client on-call |
| Security scanning | SonarCloud project tokens, GitHub secrets, Dependabot | SonarCloud/GitHub | Transfer SonarCloud organization to client or regenerate tokens under client account; remove project-member tokens; Dependabot alerts routed to client. | Client engineering lead |

## 2. Pre-handover security checklist

- [ ] All shared passwords (AWS root/break-glass, GitHub, Jira, database,
      SonarCloud, Resend, Google AI, email accounts) are **changed** or rotated
      after transfer, and any password stored in chat/notes is revoked.
- [ ] Every project-team personal account is removed from GitHub org admin,
      AWS IAM/SSO, Jira admin, Resend, Google Cloud, SonarCloud and registrar.
- [ ] MFA is enforced for client GitHub org owners, AWS root/break-glass and
      IAM administrators, Jira admins and domain registrar.
- [ ] AWS access keys/PATs/SSH keys created by the project team are revoked;
      CI deploys only through GitHub OIDC (no static AWS keys).
- [ ] `production` GitHub environment requires client reviewers; branch
      protection requires PR review and green CI on both repos.
- [ ] `RESEND_API_KEY`, `GEMINI_API_KEY`, database password and JWT secret are
      rotated; live startup refuses to run without Resend key (`REQUIRE_EMAIL_KEY=true`).
- [ ] Staging and production Terraform state buckets are in the client AWS
      account, encrypted, versioned and inaccessible to former team members.
- [ ] Backups verified: latest production snapshot exists, local restore drill
      recorded in RUNBOOK.md; schedule client's first staging restore rehearsal.
- [ ] Domain DNS/certificate renewal verified, HTTPS redirect/CSP/WAF active.
- [ ] Billing alarms/budgets configured in the client AWS account; cost
      estimate reviewed (RUNBOOK.md §6).
- [ ] Unused sample/demo accounts and demo password documented in DEMO.md are
      disabled or removed from production before sign-off.

## 3. Environment credential register (no secrets in Git)

Record only the vault location and last rotation date here; never store
passwords, API keys, tokens or private keys in this document.

| Credential | Stored in | Last rotated | Rotated by |
|---|---|---|---|
| AWS break-glass root | Client password manager | | |
| AWS IAM/SSO users | Client identity provider | | |
| Database password | AWS Secrets Manager `talentpipe/<env>/db-password` | | |
| JWT signing secret | AWS Secrets Manager `talentpipe/<env>/jwt` | | |
| Resend API key | AWS Secrets Manager `talentpipe/<env>/resend-api-key` | | |
| Gemini API key | AWS Secrets Manager `talentpipe/<env>/gemini-api-key` | | |
| GitHub org/repo admin | Client GitHub org owners | | |
| Jira admin | Client Atlassian org owners | | |
| Domain registrar | Client registrar account | | |
| SonarCloud token | GitHub/SonarCloud client org | | |

## 4. Handover meeting and sign-off

The handover meeting walks through: repository and branch model, staging gate
and production approval, Terraform apply workflow, secrets rotation, monitoring
and alarm response, backup restore procedure, domain/cert renewal, cost
estimate, and access removal confirmation.

**Confirmation:** every item above is complete, no project-team personal
credentials retain access, and all shared secrets have been rotated.

| Role | Name | Signature | Date |
|---|---|---|---|
| Client representative | | | |
| Project lead | Minoli | | |
| Backend/infrastructure handover | Ravindu | | |
| Witness (optional) | | | |

**References**

- [Architecture](ARCHITECTURE.md)
- [API reference](API.md)
- [Deployment guide](DEPLOYMENT.md)
- [Operations runbook](RUNBOOK.md)
- [Decision records](DECISIONS.md)
