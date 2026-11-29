package com.talentpipe.demo;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Sample extracted resume texts for the demo candidates so AI screening runs
 * realistic evaluations across strong, moderate, and weak role fits.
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
        return fullName + " — Candidate Resume\n"
                + "Summary: Motivated professional with hands-on project delivery, stakeholder communication, "
                + "and problem-solving experience across cross-functional Sri Lankan enterprise teams.";
    }

    private static Map<String, String> buildProfiles() {
        Map<String, String> all = new HashMap<>();
        all.putAll(engineeringAndProductProfiles());
        all.putAll(domainSpecialistProfiles());
        return Map.copyOf(all);
    }

    private static Map<String, String> engineeringAndProductProfiles() {
        return Map.of(
                "ashan.gunasekara@mail.test", """
                        Ashan Gunasekara — Senior Software Engineer (Backend)
                        Education: BSc (Hons) in Computer Science, University of Moratuwa (2018)
                        Certifications: AWS Certified Developer - Associate; Oracle Java SE 17 Foundation
                        Experience (6 years):
                        - Lead Backend Engineer, LankaPay Core Services (2022–Present): Designed high-throughput Java 17 and Spring Boot 3 microservices handling 1,200+ TPS payment settlements. Tuned PostgreSQL schemas, composite indexes, and partitioned ledger tables; cut p99 latency by 42%. Built event-driven reconciliation pipelines using Apache Kafka. Standardized CI/CD with Docker, Git, and Jenkins.
                        - Software Engineer, FinCore Colombo (2020–2022): Built REST APIs in Java, Spring Data JPA, and PostgreSQL with Testcontainers and JUnit 5 (>90% coverage).
                        Core Skills: Java, Spring Boot, PostgreSQL, Microservices, Kafka, Docker, Git, Jenkins, REST APIs, Flyway.""",
                "mohamed.aadhil@mail.test", """
                        Mohamed Aadhil — Cloud & Platform Engineer / Backend Developer
                        Education: BSc in Software Engineering, SLIIT (2020)
                        Certifications: AWS Certified Solutions Architect - Associate
                        Experience (4 years):
                        - Senior DevOps & Platform Engineer, CloudBridge Colombo (2023–Present): Automated multi-service AWS ECS deployments with Terraform, Docker containers, Git workflows, and Jenkins pipelines. Administered PostgreSQL RDS clusters, query performance diagnostics, and zero-downtime failover. Built internal Java 17 and Spring Boot microservice health aggregators.
                        - Junior Software Engineer, Dialog Digital (2021–2023): Maintained Java REST endpoints and SQL reporting jobs; assisted with basic RabbitMQ message queues (no production Kafka experience yet).
                        Core Skills: AWS, Docker, Terraform, Jenkins, Git, Java, Spring Boot, PostgreSQL, Microservices.""",
                "hiruni.wijesinghe@mail.test", """
                        Hiruni Wijesinghe — Final-Year Software Engineering Undergraduate
                        Education: BSc (Hons) in Information Technology & Software Engineering (Expected 2027)
                        Experience (8 months academic & internship projects):
                        - Software Engineering Trainee (Part-Time Project Team, 2026): Built a campus event portal UI in React, TypeScript, Tailwind CSS, and Node.js Express backed by MySQL.
                        - Coursework: Object-oriented programming basics in Java and Git version control for university assignments. Eager to start a software engineering internship or entry-level engineering career; no production Spring Boot, PostgreSQL tuning, Kafka, or Docker deployment experience yet.
                        Core Skills: React, TypeScript, JavaScript, HTML, CSS, Git, Basic Java, MySQL.""",
                "tharushi.perera@mail.test", """
                        Tharushi Perera — Senior Frontend & Test Automation Engineer
                        Education: BSc in Computer Science, UCSC (University of Colombo School of Computing) (2019)
                        Certifications: ISTQB Certified Tester - Foundation Level
                        Experience (5 years):
                        - Senior Frontend Engineer, Ceylon Commerce (2022–Present): Built React 18, TypeScript, Next.js, and Tailwind CSS storefronts with TanStack Query and Redux Toolkit. Partnered on Playwright accessibility and automated regression suites.
                        - QA Automation Engineer, Virtusa Colombo (2020–2022): Developed Selenium, Java, and REST Assured API regression frameworks integrated with Jenkins CI.
                        Core Skills: React, TypeScript, Next.js, Tailwind CSS, Java, Selenium, REST Assured, Cypress, Accessibility.""",
                "kavindya.silva@mail.test", """
                        Kavindya Silva — Product Designer (UI/UX) & Design Systems Lead
                        Education: BA (Hons) in Interaction Design & Multimedia (2021)
                        Experience (4 years):
                        - Product Designer, FinUX Studio Colombo (2023–Present): Led user research, usability interviews, information architecture, and high-fidelity Figma prototypes for mobile banking and web applications. Built multi-brand component design systems meeting WCAG AA accessibility standards.
                        - UI Developer, PixelCraft (2021–2023): Translated Figma specs into responsive React, HTML, and CSS components with TypeScript.
                        Core Skills: Figma, User Research, Prototyping, Design Systems, Interaction Design, Accessibility, React.""");
    }

    private static Map<String, String> domainSpecialistProfiles() {
        return Map.of(
                "shalini.ramanathan@mail.test", """
                        Shalini Ramanathan — Technical Writer & Data Analytics Specialist
                        Education: BSc in Management & Information Technology (2020)
                        Experience (4 years):
                        - Technical Writer, APIFlow Systems (2022–Present): Authored OpenAPI 3.0 specifications, developer onboarding tutorials, release notes, and Markdown documentation portals using Docs-as-Code Git workflows for Java and REST microservice teams.
                        - Junior Data Analyst, FinEdge Analytics (2020–2022): Built SQL reporting queries, Python data validation scripts, and Power BI KPI dashboards across fintech lending cohorts.
                        Core Skills: Technical Writing, OpenAPI, Docs-as-Code, Markdown, Git, SQL, Python, Power BI.""",
                "yohan.fernando@mail.test", """
                        Yohan Fernando — Data Analyst (Fintech) & Trade Compliance Coordinator
                        Education: BSc in Applied Statistics & Business Analytics (2019)
                        Experience (5 years):
                        - Fintech Data Analyst, PayGrid Holdings (2022–Present): Built SQL cohort models, Python pandas data pipelines, and executive Power BI dashboards tracking loan repayment, churn, and fraud anomalies. Automated daily ETL reconciliation workflows.
                        - Trade Operations Analyst, Negombo Export Services (2019–2022): Prepared customs tariff filings and shipping schedules in ERP systems.
                        Core Skills: SQL, Python, pandas, Power BI, Financial Modeling, Data Warehousing, Customs Documentation.""",
                "nuwan.jayawardena@mail.test", """
                        Nuwan Jayawardena — Registered Intensive Care Nurse
                        Education: BSc in Nursing (2019)
                        Certifications: Sri Lanka Nursing Council Registration; Basic Life Support (BLS); ACLS
                        Experience (5 years): Managed ventilated acute-care ICU patients, haemodynamic monitoring, medication administration, and clinical ward education.""",
                "sachini.dias@mail.test", """
                        Sachini Dias — Registered Pharmacist & Clinical Care Specialist
                        Education: Bachelor of Pharmacy (BPharm) (2021)
                        Certifications: Sri Lanka Medical Council (Pharmacy) Registration
                        Experience (3 years): Outpatient prescription dispensing, patient counselling, controlled-drug inventory governance, and acute ward pharmacy support.""",
                "dinesh.rajendran@mail.test", """
                        Dinesh Kumar Rajendran — Logistics & E-Commerce Fulfilment Lead
                        Education: Diploma in Supply Chain & Freight Management (2016)
                        Experience (6 years): Directed 3PL freight forwarding, Colombo port customs clearance, WMS/TMS dispatching, and 99.2% SLA last-mile warehouse fulfilment.""",
                "sanduni.karunaratne@talentconsult.test", """
                        Sanduni Karunaratne — Consultant Cardiologist
                        Education: MD in Medicine; Board Certification in Cardiology
                        Certifications: Sri Lanka Medical Council Specialist Registration
                        Experience (10 years): Interventional cardiology, echocardiography, heart failure clinic leadership, and clinical supervision of registrars.""");
    }
}
