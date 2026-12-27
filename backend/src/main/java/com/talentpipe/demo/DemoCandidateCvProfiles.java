package com.talentpipe.demo;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Sample extracted resume texts for IT-only demo candidates across Senior,
 * Mid, and Intern levels so vector similarity and matching benchmarks run
 * across realistic strong, adjacent, and mismatched IT role fits.
 */
final class DemoCandidateCvProfiles {

    private static final Map<String, String> PROFILES = buildProfiles();

    private DemoCandidateCvProfiles() {
        // static data holder
    }

    static String cvTextFor(String email, String fullName) {
        String key = email == null ? "" : email.toLowerCase(Locale.ROOT);
        String profile = PROFILES.get(key);
        if (profile != null) {
            return profile;
        }
        return fullName + " — Software Engineering Candidate\n"
                + "Summary: Information Technology professional with collaborative agile delivery, "
                + "problem-solving, and software project experience.";
    }

    private static Map<String, String> buildProfiles() {
        Map<String, String> all = new HashMap<>();
        all.putAll(engineeringAndCloudProfiles());
        all.putAll(specialistAndInternProfiles());
        return Map.copyOf(all);
    }

    private static Map<String, String> engineeringAndCloudProfiles() {
        return Map.of(
                "ashan.gunasekara@mail.test", """
                        Ashan Gunasekara — Senior Backend Engineer (Java / Spring Boot)
                        Education: BSc (Hons) in Computer Science, University of Moratuwa (2018)
                        Certifications: AWS Certified Developer - Associate; Oracle Certified Professional: Java SE 17
                        Experience (6 years):
                        - Lead Backend Engineer, LankaPay Core Services (2022–Present): Designed high-throughput Java 17 and Spring Boot 3 microservices handling 1,200+ TPS payment settlements. Tuned PostgreSQL schemas, composite indexes, and partitioned ledger tables; cut p99 latency by 42%. Built event-driven reconciliation pipelines using Apache Kafka.
                        - Software Engineer, FinCore Colombo (2020–2022): Built idempotent REST APIs in Java, Spring Data JPA, Flyway, and PostgreSQL with JUnit 5 and Testcontainers (>90% coverage).
                        Core Skills: Java, Spring Boot, PostgreSQL, Microservices, Kafka, REST APIs, Flyway, Distributed Systems.""",
                "mohamed.aadhil@mail.test", """
                        Mohamed Aadhil — Senior DevOps & Cloud Platform Engineer
                        Education: BSc in Software Engineering, SLIIT (2020)
                        Certifications: AWS Certified SysOps Administrator - Associate; Certified Kubernetes Administrator (CKA)
                        Experience (5 years):
                        - Senior DevOps Engineer, CloudBridge Colombo (2023–Present): Operated multi-region AWS EKS Kubernetes clusters, Terraform infrastructure-as-code modules, Argo CD GitOps delivery, and Jenkins CI/CD pipelines. Built Prometheus and Grafana observability dashboards and led post-incident reviews.
                        - Cloud Platform Engineer, Dialog Digital (2021–2023): Automated Docker container builds, Linux server hardening, shell scripting, and zero-downtime blue/green deployments on AWS and GCP.
                        Core Skills: AWS, Kubernetes, Terraform, CI/CD, Docker, Jenkins, Git, Linux, Prometheus, Grafana, Argo CD, Bash.""",
                "tharushi.perera@mail.test", """
                        Tharushi Perera — Senior Frontend Engineer (React & TypeScript)
                        Education: BSc in Computer Science, UCSC (2019)
                        Experience (5 years):
                        - Senior Frontend Engineer, Ceylon Commerce (2022–Present): Led customer-facing React 18, TypeScript, Next.js, and Tailwind CSS storefronts serving 400k monthly users. Maintained a shared Storybook component library with WCAG 2.1 AA accessibility and Core Web Vitals optimization.
                        - Frontend Developer, CreativeSoft Colombo (2020–2022): Built accessible SPAs in React, CSS, TanStack Query, Testing Library, and Playwright end-to-end checks.
                        Core Skills: React, TypeScript, Next.js, CSS, Tailwind CSS, Testing Library, Storybook, Playwright, Accessibility.""",
                "dinesh.rajendran@mail.test", """
                        Dinesh Kumar Rajendran — Full-Stack Engineer (Node.js & React)
                        Education: BSc (Hons) in Software Engineering, University of Kelaniya (2020)
                        Experience (5 years):
                        - Senior Full-Stack Engineer, CommerceGrid (2022–Present): Shipped multi-tenant e-commerce APIs and merchant dashboards using Node.js, NestJS, TypeScript, React, PostgreSQL, Redis, and RabbitMQ. Deployed containerized services with Docker Compose behind Nginx.
                        - Full-Stack Developer, LankaCart (2020–2022): Developed REST/GraphQL order webhooks, Stripe/PayHere payment integrations, JWT RBAC authentication, and automated integration tests.
                        Core Skills: Node.js, NestJS, Express, React, TypeScript, PostgreSQL, Redis, RabbitMQ, Docker, REST APIs, GraphQL.""",
                "hiruni.wijesinghe@mail.test", """
                        Hiruni Wijesinghe — QA Automation Engineer
                        Education: BSc (Hons) in Information Technology, SLIIT (2022)
                        Certifications: ISTQB Certified Tester - Foundation Level
                        Experience (3 years):
                        - QA Automation Engineer, VeracityLabs Colombo (2023–Present): Designed Selenium, Cypress, and REST Assured automated regression frameworks in Java and TypeScript for web and API releases. Integrated test suites into CI pipelines and tracked defect metrics.
                        - Associate QA Engineer, Virtusa Colombo (2022–2023): Authored risk-based test plans, API contract checks in Postman, JMeter load scripts, and exploratory accessibility tests.
                        Core Skills: Selenium, Cypress, REST Assured, Java, Playwright, Test Design, JMeter, Postman, API Testing.""");
    }

    private static Map<String, String> specialistAndInternProfiles() {
        return Map.of(
                "kavindya.silva@mail.test", """
                        Kavindya Silva — Product Designer (UI/UX) & Design Systems Lead
                        Education: BA (Hons) in Interaction Design & Multimedia (2021)
                        Experience (4 years):
                        - Product Designer, FinUX Studio Colombo (2023–Present): Led user research interviews, usability testing, journey mapping, wireframes, and high-fidelity Figma prototypes for mobile banking apps. Built multi-brand Figma design systems adhering to WCAG AA accessibility.
                        - UI Designer, PixelCraft (2021–2023): Crafted responsive mobile and web interface specs, interactive prototypes, and design handoff documentation.
                        Core Skills: Figma, User Research, Prototyping, Interaction Design, Design Systems, Usability Testing, Accessibility.""",
                "shalini.ramanathan@mail.test", """
                        Shalini Ramanathan — Technical Writer & Developer Documentation Specialist
                        Education: BSc in Management & Information Technology (2020)
                        Experience (4 years):
                        - Technical Writer, APIFlow Systems (2022–Present): Authored OpenAPI 3.0 specifications, developer onboarding guides, SDK tutorials, and release notes using Markdown and Docs-as-Code Git workflows for REST APIs.
                        - Developer Relations Associate, CloudDocs Lanka (2020–2022): Produced architecture walkthroughs, changelog articles, and interactive API quickstarts for developer communities.
                        Core Skills: Technical Writing, OpenAPI, Markdown, REST APIs, Docs-as-Code, Git, Developer Guides, Content Strategy.""",
                "nuwan.jayawardena@mail.test", """
                        Nuwan Jayawardena — Cloud & DevOps Undergraduate (Intern Candidate)
                        Education: BSc (Hons) in Computer Science, University of Colombo (Expected 2027)
                        Certifications: AWS Cloud Practitioner Essentials (Coursework)
                        Academic & Project Experience (6 months):
                        - Built a containerised web app lab using Docker, Docker Compose, GitHub Actions CI/CD, and Nginx on an AWS EC2 free-tier instance.
                        - Completed Terraform infrastructure-as-code exercises, basic Kubernetes pod deployments, Linux shell scripting, and Python monitoring scripts. Seeking a full-time DevOps internship.
                        Core Skills: Docker, Git, GitHub Actions, CI/CD, AWS, Terraform, Kubernetes Basics, Linux, Python, Bash.""",
                "sachini.dias@mail.test", """
                        Sachini Dias — Full-Stack Software Engineering Undergraduate (Intern Candidate)
                        Education: BSc (Hons) in Software Engineering, University of Westminster / IIT (Expected 2027)
                        Academic & Project Experience (8 months):
                        - Developed a campus booking portal and e-commerce storefront using React, Next.js, Node.js, Express, and MongoDB with Git version control.
                        - Used Docker Compose locally for project packaging and wrote basic Python scripts for coursework. No Terraform, Kubernetes, Jenkins, or AWS production experience yet.
                        Core Skills: React, Next.js, Node.js, Express, MongoDB, JavaScript, TypeScript, Git, Docker Basics, Python.""",
                "yohan.fernando@mail.test", """
                        Yohan Fernando — Data Analyst (Fintech) & BI Engineer
                        Education: BSc in Applied Statistics & Data Science (2020)
                        Experience (4 years):
                        - Fintech Data Analyst, PayGrid Holdings (2022–Present): Built SQL cohort models, Python pandas pipelines, dbt transformations, and executive Power BI dashboards tracking loan repayment, churn, and fraud anomalies.
                        - Junior BI Analyst, LankaFin Analytics (2020–2022): Automated daily ETL reconciliation workflows, KPI reporting tables, and statistical A/B test evaluations in PostgreSQL and Python.
                        Core Skills: SQL, Python, pandas, Power BI, dbt, Statistics, Data Warehousing, ETL, PostgreSQL, Financial Analytics.""",
                "sanduni.karunaratne@talentconsult.test", """
                        Sanduni Karunaratne — Principal Cloud Security Architect
                        Education: MSc in Information Security, University of Moratuwa (2018); BSc in Computer Science (2014)
                        Certifications: CISSP; AWS Certified Security - Specialty; CCSP
                        Experience (10 years):
                        - Principal Cloud Security Architect, CyberShield Asia (2021–Present): Designed Zero Trust AWS and Kubernetes security architectures, IAM least-privilege guardrails, KMS envelope encryption, Terraform policy-as-code, SIEM detection rules, and SOC 2 / ISO 27001 controls.
                        - Security Engineer, FinGuard Lanka (2017–2021): Led application threat modeling, OWASP penetration tests, SAST/DAST pipeline gates, and incident response playbooks.
                        Core Skills: AWS Security, Zero Trust, IAM, Kubernetes Security, Terraform, SIEM, OWASP, Threat Modeling, ISO 27001, CISSP.""");
    }
}
