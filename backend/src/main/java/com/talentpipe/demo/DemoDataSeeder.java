package com.talentpipe.demo;

import com.talentpipe.application.dto.UpdateApplicationStatusRequest;
import com.talentpipe.application.entity.ApplicationStatus;
import com.talentpipe.application.service.ApplicantViewer;
import com.talentpipe.application.service.ApplicationService;
import com.talentpipe.auth.dto.RoleRequest;
import com.talentpipe.auth.entity.InvitationToken;
import com.talentpipe.auth.entity.SystemRole;
import com.talentpipe.auth.entity.TenantRole;
import com.talentpipe.auth.entity.User;
import com.talentpipe.auth.entity.UserStatus;
import com.talentpipe.auth.repository.InvitationTokenRepository;
import com.talentpipe.auth.repository.TenantRoleRepository;
import com.talentpipe.auth.repository.UserRepository;
import com.talentpipe.auth.service.TenantRoleService;
import com.talentpipe.candidate.entity.Candidate;
import com.talentpipe.candidate.repository.CandidateRepository;
import com.talentpipe.candidate.validator.CandidateNicValidator;
import com.talentpipe.common.util.SecureTokens;
import com.talentpipe.job.dto.HiringTeamRequest;
import com.talentpipe.job.dto.IdealMatchingRequest;
import com.talentpipe.job.dto.InterviewPanelRequest;
import com.talentpipe.job.dto.InterviewPanelResponse;
import com.talentpipe.job.dto.MatchingCriterionRequest;
import com.talentpipe.job.dto.ScorecardRequest;
import com.talentpipe.job.entity.EmploymentType;
import com.talentpipe.job.entity.MatchingCategory;
import com.talentpipe.job.entity.MatchingRequirement;
import com.talentpipe.job.entity.PayPeriod;
import com.talentpipe.job.entity.ShiftType;
import com.talentpipe.job.entity.VacancyStatus;
import com.talentpipe.job.entity.WeekDay;
import com.talentpipe.job.entity.WorkplaceType;
import com.talentpipe.job.service.InterviewPanelService;
import com.talentpipe.job.service.InterviewScorecardService;
import com.talentpipe.job.service.JobVacancyService;
import com.talentpipe.job.service.VacancyHiringTeamService;
import com.talentpipe.job.service.VacancyViewer;
import com.talentpipe.pipeline.dto.PipelineStageRequest;
import com.talentpipe.pipeline.dto.PipelineTemplateRequest;
import com.talentpipe.pipeline.entity.StageType;
import com.talentpipe.pipeline.service.PipelineTemplateService;
import com.talentpipe.security.Permission;
import com.talentpipe.tenant.dto.UpdateCompanyProfileRequest;
import com.talentpipe.tenant.dto.UpdateTenantSettingsRequest;
import com.talentpipe.tenant.service.TenantService;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Fills the database with a believable demo: three companies with their
 * teams, roles, profiles, vacancies in every state, hiring teams, pipeline
 * templates, candidates and applications. Every login is listed in
 * {@code docs/DEMO.md}; they all share the password set by
 * {@code talentpipe.demo.password} ({@code application-demo.yml}).
 *
 * <p><strong>Only with the {@code demo} profile</strong>
 * ({@code SPRING_PROFILES_ACTIVE=demo}), and only once: if the first demo
 * company already exists it does nothing. Never enable it in production.</p>
 *
 * <p>Goes through the real services wherever one exists, so the data obeys
 * the same rules as anything a user creates: profiles are normalized,
 * vacancies are validated, published and closed through their lifecycle,
 * custom roles are created (and audited) by the Owner. People are saved
 * directly — signing up and accepting an invitation need an inbox. A demo
 * seeder is the one place allowed to reach into several modules at once.</p>
 *
 * <p>All addresses use the reserved {@code .test} domain, so nothing can
 * ever be emailed to a real person.</p>
 */
@Component
@Profile("demo")
// Before the embedding backfill, so the CVs seeded on a first start are embedded by it.
@Order(Ordered.HIGHEST_PRECEDENCE)
public class DemoDataSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoDataSeeder.class);

    /** The first company seeded; its presence means the demo is already loaded. */
    static final String MARKER_SUBDOMAIN = "lumora";

    /** In two companies and a candidate too, with one password: signs in through the picker. */
    static final String CONSULTANT_EMAIL = "sanduni.karunaratne@talentconsult.test";

    private static final String TIMEZONE_COLOMBO = "Asia/Colombo";
    private static final ZoneId COLOMBO = ZoneId.of(TIMEZONE_COLOMBO);
    private static final String LANG_ENGLISH = "English";
    private static final String PROVINCE_WESTERN = "Western Province";
    private static final String BENEFIT_TRAINING = "TRAINING";
    private static final String BENEFIT_REMOTE_HYBRID = "REMOTE_HYBRID";
    private static final String BENEFIT_HEALTH_INSURANCE = "HEALTH_INSURANCE";
    private static final String BENEFIT_FLEXIBLE_HOURS = "FLEXIBLE_HOURS";
    private static final String BENEFIT_PERFORMANCE_BONUS = "PERFORMANCE_BONUS";
    private static final String BENEFIT_MEALS = "MEALS";
    private static final String BENEFIT_TRANSPORT = "TRANSPORT";
    private static final String BENEFIT_PAID_LEAVE = "PAID_LEAVE";
    private static final String DEPT_ENGINEERING = "Engineering";
    private static final String DEPT_PRODUCT = "Product";
    private static final String STAGE_APP_RECEIVED = "Application received";
    private static final String LOC_COLOMBO_03 = "Colombo 03, Sri Lanka";
    private static final String LOC_COLOMBO_05 = "Colombo 05, Sri Lanka";
    private static final String LOC_REMOTE_SRI_LANKA = "Remote, Sri Lanka";
    private static final String PIPELINE_TECHNICAL = "TECHNICAL";
    private static final String LKR = "LKR — Sri Lankan rupee";
    private static final String COLOMBO_CITY = "Colombo";
    private static final String SRI_LANKA = "Sri Lanka";
    private static final String DEGREE_IT = "BSc in Computer Science, Software Engineering or a related field";
    private static final String RIGHT_TO_WORK = "Do you have the right to work in Sri Lanka?";
    private static final String NOTICE = "What is your notice period?";
    private static final String SKILL_JAVA = "Java";
    private static final String SKILL_SPRING_BOOT = "Spring Boot";
    private static final String INDUSTRY_IT = "Information Technology";
    private static final String SIZE_201_500 = "201–500 employees";
    private static final String DEPT_PLATFORM = "Platform";
    private static final String DEPT_API_PLATFORM = "API Platform";
    private static final String STAGE_OFFER_ONBOARDING = "Offer and onboarding";
    private static final String SKILL_MICROSERVICES = "Microservices";
    private static final String SKILL_POSTGRESQL = "PostgreSQL";
    private static final String SKILL_REST_APIS = "REST APIs";
    private static final String SKILL_KAFKA = "Kafka";
    private static final String SKILL_KUBERNETES = "Kubernetes";
    private static final String SKILL_DOCKER = "Docker";
    private static final String SKILL_JENKINS = "Jenkins";
    private static final String SKILL_LINUX = "Linux";
    private static final String SKILL_TERRAFORM = "Terraform";
    private static final String SKILL_PYTHON = "Python";
    private static final String SKILL_REDIS = "Redis";

    private final TenantService tenantService;
    private final TenantRoleService tenantRoleService;
    private final TenantRoleRepository tenantRoleRepository;
    private final UserRepository userRepository;
    private final InvitationTokenRepository invitationTokenRepository;
    private final CandidateRepository candidateRepository;
    private final JobVacancyService vacancyService;
    private final VacancyHiringTeamService hiringTeamService;
    private final InterviewPanelService interviewPanelService;
    private final InterviewScorecardService scorecardService;
    private final PipelineTemplateService pipelineTemplateService;
    private final ApplicationService applicationService;
    private final DemoCandidateCvSeeder candidateCvSeeder;
    private final PasswordEncoder passwordEncoder;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    /** One password for every demo account; the workspace picker needs the same one anyway. */
    private final String demoPassword;

    /** What the seed creates, for the backdating step that follows it. */
    private final List<Posted> posted = new ArrayList<>();
    private final List<Applied> applied = new ArrayList<>();
    /** Each company's first template, by tenant: the pipeline its vacancies are filed on. */
    private final Map<UUID, UUID> hiringTemplates = new HashMap<>();
    private String passwordHash;
    private LocalDate today;

    @SuppressWarnings("java:S107") // a seeder touches every module by design
    public DemoDataSeeder(TenantService tenantService,
                          TenantRoleService tenantRoleService,
                          TenantRoleRepository tenantRoleRepository,
                          UserRepository userRepository,
                          InvitationTokenRepository invitationTokenRepository,
                          CandidateRepository candidateRepository,
                          JobVacancyService vacancyService,
                          VacancyHiringTeamService hiringTeamService,
                          InterviewPanelService interviewPanelService,
                          InterviewScorecardService scorecardService,
                          PipelineTemplateService pipelineTemplateService,
                          ApplicationService applicationService,
                          DemoCandidateCvSeeder candidateCvSeeder,
                          PasswordEncoder passwordEncoder,
                          JdbcTemplate jdbc,
                          PlatformTransactionManager transactionManager,
                          @Value("${talentpipe.demo.password}") String demoPassword) {
        this.tenantService = tenantService;
        this.tenantRoleService = tenantRoleService;
        this.tenantRoleRepository = tenantRoleRepository;
        this.userRepository = userRepository;
        this.invitationTokenRepository = invitationTokenRepository;
        this.candidateRepository = candidateRepository;
        this.vacancyService = vacancyService;
        this.hiringTeamService = hiringTeamService;
        this.interviewPanelService = interviewPanelService;
        this.scorecardService = scorecardService;
        this.pipelineTemplateService = pipelineTemplateService;
        this.applicationService = applicationService;
        this.candidateCvSeeder = candidateCvSeeder;
        this.passwordEncoder = passwordEncoder;
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
        this.demoPassword = demoPassword;
    }

    @Override
    public void run(ApplicationArguments args) {
        seedIfEmpty();
    }

    /**
     * Seeds everything in one transaction, then spreads the dates over the
     * past weeks so the board and dashboards look lived in.
     *
     * @return {@code false} when the demo data was already there
     */
    public boolean seedIfEmpty() {
        if (tenantService.findBySubdomain(MARKER_SUBDOMAIN).isPresent()) {
            log.info("Demo data already present (company '{}'); nothing seeded.", MARKER_SUBDOMAIN);
            return false;
        }
        posted.clear();
        applied.clear();
        hiringTemplates.clear();
        transactions.executeWithoutResult(status -> seed());
        transactions.executeWithoutResult(status -> backdate(Instant.now()));
        log.info("Demo data seeded: 3 companies, {} vacancies, {} applications. The logins are listed "
                + "in docs/DEMO.md.", posted.size(), applied.size());
        return true;
    }

    // ================================================================== seed

    private void seed() {
        passwordHash = passwordEncoder.encode(demoPassword);
        today = LocalDate.now(COLOMBO);

        Candidates candidates = candidates();
        seedLumora(candidates);
        seedSerendib(candidates);
        seedHarbourline(candidates);
    }

    // ---------------------------------------------------------------- Lumora

    private void seedLumora(Candidates c) {
        Company lumora = company("Lumora Technologies", MARKER_SUBDOMAIN,
                "Dilini", "Wickramasinghe", "dilini.wickramasinghe@lumora.test");
        tenantService.updateProfile(lumora.tenantId, new UpdateCompanyProfileRequest(
                "Lumora Technologies",
                "Engineering the software that runs Sri Lankan business",
                INDUSTRY_IT, "Private limited company", SIZE_201_500, 2014,
                "Lumora Technologies builds cloud platforms for banks, insurers and retailers across "
                        + "South Asia. From our engineering centre in Colombo, 280 engineers, designers and "
                        + "product people ship software used by more than two million customers every day. "
                        + "We work in small, autonomous teams, release several times a week and invest "
                        + "heavily in the people who build our products.",
                "To give every business in the region software as dependable as the people who run it.",
                "A South Asia where world-class products are designed and built at home.",
                "Lumora Technologies (Private) Limited", "PV 104582",
                TIMEZONE_COLOMBO, LKR, LANG_ENGLISH,
                "hello@lumora.test", "careers@lumora.test", "+94 11 245 7800", "+94 77 245 7800",
                "https://lumora.test", null, null, null, null,
                COLOMBO_CITY, PROVINCE_WESTERN, "00300", SRI_LANKA,
                List.of(BENEFIT_REMOTE_HYBRID, BENEFIT_FLEXIBLE_HOURS, BENEFIT_HEALTH_INSURANCE, BENEFIT_TRAINING,
                        BENEFIT_PERFORMANCE_BONUS, "CAREER_DEVELOPMENT"),
                List.of("Colombo 03 (headquarters)", "Kandy"),
                List.of(DEPT_ENGINEERING, DEPT_PLATFORM, "Quality Engineering", "Design", "Data", DEPT_PRODUCT),
                List.of("Finance & Banking")));
        tenantService.updateSettings(lumora.tenantId, new UpdateTenantSettingsRequest(false, true, true));

        UUID kasun = member(lumora, SystemRole.RECRUITER, "Kasun", "Perera", "kasun.perera@lumora.test");
        UUID arjun = member(lumora, SystemRole.INTERVIEWER, "Arjun", "Selvaraj", "arjun.selvaraj@lumora.test");
        UUID nimesha = member(lumora, SystemRole.INTERVIEWER, "Nimesha", "Jayasuriya",
                "nimesha.jayasuriya@lumora.test");
        // Joined as an interviewer, then promoted: leaves a role change in the audit trail.
        UUID shanaya = member(lumora, SystemRole.INTERVIEWER, "Shanaya", "Fernando",
                "shanaya.fernando@lumora.test");
        tenantRoleService.changeMemberRole(lumora.tenantId, lumora.ownerId, shanaya,
                lumora.roles.get(SystemRole.RECRUITER).getId());

        TenantRole coordinator = customRole(lumora, "Hiring Coordinator",
                "Runs the interview calendar and keeps the hiring team in step.",
                Permission.TEAM_VIEW, Permission.TEAM_INVITE, Permission.APPLICATIONS_VIEW_ALL,
                Permission.INTERVIEWS_SCHEDULE);
        TenantRole junior = customRole(lumora, "Junior Recruiter",
                "Drafts and runs their own vacancies; sees only the ones they work on.",
                Permission.JOBS_MANAGE, Permission.APPLICATIONS_MANAGE);
        member(lumora, coordinator, "Fathima", "Rizvi", "fathima.rizvi@lumora.test");
        UUID tharindu = member(lumora, junior, "Tharindu", "Bandara", "tharindu.bandara@lumora.test");
        invited(lumora, SystemRole.INTERVIEWER, "Ishara", "Gunawardena", "ishara.gunawardena@lumora.test");

        template(lumora, "Engineering hiring",
                "Technical screen, a pairing interview and a conversation about how we work.", 75, 50, true,
                stage(StageType.POST_APPLICATION, STAGE_APP_RECEIVED, null),
                stage(StageType.SCREENING, "Recruiter screen", null),
                stage(StageType.INTERVIEW, "Technical interview", 70),
                stage(StageType.INTERVIEW, "Team and values interview", 60),
                stage(StageType.ONBOARD, STAGE_OFFER_ONBOARDING, null));
        template(lumora, "Graduate and internship programme",
                "For interns and graduate engineers: an aptitude test and one panel interview.", 70, 45, false,
                stage(StageType.POST_APPLICATION, STAGE_APP_RECEIVED, null),
                stage(StageType.SCREENING, "Aptitude test", null),
                stage(StageType.INTERVIEW, "Panel interview", 60),
                stage(StageType.ONBOARD, STAGE_OFFER_ONBOARDING, null));

        List<String> perks = List.of(BENEFIT_REMOTE_HYBRID, BENEFIT_FLEXIBLE_HOURS, BENEFIT_HEALTH_INSURANCE, BENEFIT_TRAINING,
                BENEFIT_PERFORMANCE_BONUS);

        Posted backend = post(lumora, kasun, DemoVacancy.live("Senior Backend Engineer", 9)
                .in(DEPT_ENGINEERING, LOC_COLOMBO_03).openings(2)
                .as(EmploymentType.FULL_TIME, WorkplaceType.HYBRID).closesInDays(28)
                .about("Design and run the Java microservices behind our core banking platform, used by "
                                + "1.2 million customers a day.",
                        """
                        You will join the Payments squad, one of six product teams building our cloud \
                        banking platform on Java 17, Spring Boot, PostgreSQL, and Kafka. The squad owns \
                        low-latency REST APIs and transactional settlement pipelines that move money for \
                        retail and business customers in production.

                        We value clean domain modeling, strong SQL query tuning, thorough automated \
                        testing, and generous code reviews that help grow engineers around you.

                        You will work two days a week from our Colombo 03 office.""")
                .responsibilities(
                        "Design, build and operate Java 17 and Spring Boot microservices on Kubernetes",
                        "Model transactional PostgreSQL schemas, indexes, and high-throughput Kafka event flows",
                        "Lead technical design for resilient payment REST APIs and idempotent webhooks",
                        "Review code, uphold high test coverage, and mentor two to three engineers")
                .skills(List.of(SKILL_JAVA, SKILL_SPRING_BOOT, SKILL_POSTGRESQL, SKILL_REST_APIS, SKILL_MICROSERVICES),
                        List.of(SKILL_KAFKA, SKILL_KUBERNETES, "AWS"))
                .tools(SKILL_DOCKER, "Git", SKILL_JENKINS)
                .experience(5, "Bachelor’s degree")
                .certifications("AWS Certified Developer – Associate", "Oracle Certified Professional: Java SE 17")
                .otherRequirements("Hands-on experience debugging production JVMs and PostgreSQL slow queries.")
                .pays(LKR, 450_000, 650_000L, PayPeriod.MONTHLY).benefits(perks).pipeline(PIPELINE_TECHNICAL)
                .screening(RIGHT_TO_WORK, NOTICE, "Which Java version do you use in production today?")
                .switches(true, true)
                .idealMatching(new IdealMatchingRequest(
                        true,
                        List.of(
                                new MatchingCriterionRequest(
                                        MatchingCategory.TECHNICAL_SKILL, SKILL_JAVA, 30, MatchingRequirement.MUST_HAVE),
                                new MatchingCriterionRequest(
                                        MatchingCategory.TECHNICAL_SKILL, SKILL_SPRING_BOOT, 25,
                                        MatchingRequirement.MUST_HAVE),
                                new MatchingCriterionRequest(
                                        MatchingCategory.TECHNICAL_SKILL, SKILL_POSTGRESQL, 20,
                                        MatchingRequirement.MUST_HAVE),
                                new MatchingCriterionRequest(
                                        MatchingCategory.TECHNICAL_SKILL, SKILL_MICROSERVICES, 15,
                                        MatchingRequirement.PREFERRED),
                                new MatchingCriterionRequest(
                                        MatchingCategory.TECHNICAL_SKILL, SKILL_KAFKA, 10,
                                        MatchingRequirement.PREFERRED)),
                        List.of("Computer Science", "Software Engineering"),
                        List.of("AWS Certified Developer – Associate",
                                "Oracle Certified Professional: Java SE 17")))
                .recruitedBy(kasun, arjun).withTeamMembers(nimesha));

        Posted frontend = post(lumora, kasun, DemoVacancy.live("Frontend Engineer (React)", 6)
                .in(DEPT_ENGINEERING, LOC_REMOTE_SRI_LANKA)
                .as(EmploymentType.FULL_TIME, WorkplaceType.REMOTE).closesInDays(24)
                .about("Build the customer-facing web apps of our retail and banking products in React "
                                + "and TypeScript.",
                        """
                        Our web apps are how most customers meet Lumora. You will work with designers \
                        and backend engineers to ship accessible, fast interfaces, and help shape \
                        the shared component library every team uses.

                        This role is fully remote within Sri Lanka, with a team day in Colombo once a month.""")
                .responsibilities(
                        "Build features in React and TypeScript from design to production",
                        "Contribute to and maintain our shared design system",
                        "Keep pages fast and accessible (WCAG 2.1 AA)",
                        "Write unit and end-to-end tests")
                .skills(List.of("React", "TypeScript", "CSS", "Testing Library"),
                        List.of("Next.js", "Storybook", "Playwright"))
                .experience(3, DEGREE_IT)
                .pays(LKR, 300_000, 450_000L, PayPeriod.MONTHLY).benefits(perks).pipeline(PIPELINE_TECHNICAL)
                .screening(RIGHT_TO_WORK, "Link to a project you are proud of")
                .switches(true, false)
                .recruitedBy(shanaya, arjun).withTeamMembers(nimesha));

        Posted devops = post(lumora, kasun, DemoVacancy.live("DevOps Engineer", 12)
                .in(DEPT_PLATFORM, LOC_COLOMBO_03)
                .as(EmploymentType.FULL_TIME, WorkplaceType.HYBRID).closesInDays(20)
                .about("Run the AWS and Kubernetes platform that every Lumora team deploys to.",
                        "The Platform team gives product teams a paved road to production: CI/CD, "
                                + "observability, infrastructure as code and a reliable Kubernetes estate. "
                                + "You will automate the boring parts and make the hard parts safe.")
                .responsibilities(
                        "Operate and improve our EKS clusters and CI/CD pipelines",
                        "Manage infrastructure with Terraform",
                        "Build dashboards and alerts that teams actually use",
                        "Lead blameless post-incident reviews")
                .skills(List.of("AWS", SKILL_KUBERNETES, SKILL_TERRAFORM, "CI/CD", SKILL_LINUX),
                        List.of("Prometheus", "Grafana", "Argo CD"))
                .tools(SKILL_DOCKER, "Git", "Azure", SKILL_JENKINS)
                .experience(4, DEGREE_IT).certifications("AWS Certified SysOps Administrator (preferred)")
                .pays(LKR, 400_000, 550_000L, PayPeriod.MONTHLY).benefits(perks).pipeline(PIPELINE_TECHNICAL)
                .screening(RIGHT_TO_WORK, NOTICE)
                .recruitedBy(kasun, arjun));

        Posted qa = post(lumora, shanaya, DemoVacancy.live("QA Automation Engineer", 4)
                .in("Quality Engineering", LOC_COLOMBO_03)
                .as(EmploymentType.FULL_TIME, WorkplaceType.ON_SITE).closesInDays(26)
                .about("Automate the tests that let our teams release with confidence several times a week.",
                        "You will build and maintain API and UI test suites, work with developers on "
                                + "testability, and keep our release pipeline green.")
                .responsibilities(
                        "Write automated API and UI tests",
                        "Own the regression suite for two product areas",
                        "Work with developers to design testable features")
                .skills(List.of("Selenium", SKILL_JAVA, "REST Assured", "Test design"),
                        List.of("Cypress", "Performance testing"))
                .experience(2, "Degree in Computing, Software Engineering or equivalent")
                .certifications("ISTQB Foundation Level (preferred)")
                .pays(LKR, 220_000, 320_000L, PayPeriod.MONTHLY).benefits(perks)
                .screening(RIGHT_TO_WORK)
                .switches(false, true)
                .recruitedBy(shanaya, nimesha));

        Posted designer = post(lumora, shanaya, DemoVacancy.live("Product Designer (UI/UX)", 15)
                .in("Design", LOC_REMOTE_SRI_LANKA)
                .as(EmploymentType.CONTRACT, WorkplaceType.REMOTE).closesInDays(14)
                .about("Twelve-month contract to redesign our mobile banking experience end to end.",
                        "You will lead research, flows and high-fidelity design for the next version of "
                                + "our mobile banking app, working with a product manager and four engineers.")
                .responsibilities(
                        "Run user research and usability tests",
                        "Design flows, prototypes and final UI in Figma",
                        "Contribute components to the design system")
                .skills(List.of("Figma", "User research", "Prototyping", "Interaction design"),
                        List.of("Design systems", "Accessibility"))
                .experience(3, "Degree or diploma in Design, HCI or a related field")
                .otherRequirements("Please include a portfolio link in your application.")
                .pays(LKR, 280_000, 380_000L, PayPeriod.MONTHLY).benefits(List.of(BENEFIT_FLEXIBLE_HOURS, BENEFIT_REMOTE_HYBRID))
                .screening("Portfolio link")
                .recruitedBy(shanaya, null));

        Posted intern = post(lumora, kasun, DemoVacancy.live("Intern - DevOps", 3)
                .in(DEPT_PLATFORM, LOC_COLOMBO_03).openings(3)
                .as(EmploymentType.INTERNSHIP, WorkplaceType.HYBRID).closesInDays(35)
                .about("Full-time DevOps internship supporting CI/CD pipelines, AWS/GCP cloud automation, "
                                + "infrastructure as code, containers, and system monitoring.",
                        """
                        Join the Platform squad to learn modern cloud operations hands-on alongside \
                        experienced DevOps engineers. You will help maintain build and deployment \
                        pipelines, containerise services, automate routine tasks, and monitor service \
                        reliability in a collaborative Agile team.""")
                .responsibilities(
                        "Assist in implementing and improving CI/CD pipelines",
                        "Support deployment and automation of cloud-based systems (AWS, GCP)",
                        "Apply best practices for infrastructure as code and containerization",
                        "Help monitor system performance, troubleshoot issues, and document configs",
                        "Explore automation and scripting improvements in Agile sprints")
                .skills(List.of("Cloud Computing", "CI/CD", "Infrastructure as Code", "Containerization", SKILL_LINUX),
                        List.of("AWS", "GCP", SKILL_PYTHON, "Bash"))
                .tools("Git", SKILL_JENKINS, SKILL_TERRAFORM, SKILL_DOCKER, SKILL_KUBERNETES, "AWS", "GCP")
                .experience(0, "Undergraduate pursuing a BSc in Computer Science, IT, or Software Engineering")
                .pays(LKR, 60_000, 80_000L, PayPeriod.MONTHLY).benefits(List.of(BENEFIT_TRAINING, BENEFIT_MEALS))
                .screening("When can you start, and for how long?")
                .recruitedBy(kasun, nimesha));

        Posted analyst = post(lumora, kasun, DemoVacancy.live("Data Analyst – Fintech", 7)
                .in("Data", LOC_COLOMBO_03).industry("Finance & Banking")
                .as(EmploymentType.FULL_TIME, WorkplaceType.HYBRID).closesInDays(21)
                .about("Turn transaction data into insight for our banking clients' product and risk teams.",
                        "You will build the reports and models our banking clients use to understand "
                                + "customer behaviour and spot risk early.")
                .responsibilities(
                        "Build dashboards and recurring reports",
                        "Analyse transaction trends with SQL and Python",
                        "Present findings to client stakeholders")
                .skills(List.of("SQL", SKILL_PYTHON, "Power BI", "Statistics"), List.of("dbt", "Banking domain"))
                .experience(2, "Degree in Statistics, Mathematics, Economics or Computing")
                .pays(LKR, 250_000, 350_000L, PayPeriod.MONTHLY).benefits(perks)
                .screening(RIGHT_TO_WORK)
                .recruitedBy(kasun, null));

        post(lumora, lumora.ownerId, DemoVacancy.draft("Engineering Manager", 2)
                .in(DEPT_ENGINEERING, LOC_COLOMBO_03)
                .about("Lead two product squads and grow their engineers.", "")
                .recruitedBy(kasun, null));
        // Filed by the junior recruiter: the one vacancy they can see.
        post(lumora, tharindu, DemoVacancy.draft("Business Analyst", 1)
                .in(DEPT_PRODUCT, LOC_COLOMBO_03)
                .about("Translate client needs into clear requirements for our product teams.", ""));

        Posted writer = post(lumora, shanaya, DemoVacancy.closed("Technical Writer", 34)
                .in(DEPT_PRODUCT, LOC_REMOTE_SRI_LANKA)
                .as(EmploymentType.PART_TIME, WorkplaceType.REMOTE).closesInDays(5)
                .about("Write the developer documentation for our banking APIs.",
                        "Part-time role writing guides, API references and release notes.")
                .responsibilities("Write and maintain API documentation", "Edit release notes")
                .skills(List.of("Technical writing", "Markdown", SKILL_REST_APIS), List.of("OpenAPI"))
                .experience(2, "Degree in English, Communication or Computing")
                .pays(LKR, 1_500, 2_200L, PayPeriod.HOURLY)
                .recruitedBy(shanaya, null));
        post(lumora, kasun, DemoVacancy.archived("Mobile Developer (Flutter)", 70)
                .in(DEPT_ENGINEERING, LOC_COLOMBO_03)
                .as(EmploymentType.FULL_TIME, WorkplaceType.HYBRID).closesInDays(5)
                .about("Build our cross-platform mobile apps in Flutter.",
                        "Filled in August — kept for reporting.")
                .responsibilities("Build features in Flutter", "Publish to the App Store and Google Play")
                .skills(List.of("Flutter", "Dart"), List.of("Firebase"))
                .experience(3, DEGREE_IT)
                .pays(LKR, 300_000, 420_000L, PayPeriod.MONTHLY)
                .recruitedBy(kasun, arjun));

        apply(c.ashan, backend, ApplicationStatus.SHORTLISTED, 1);
        apply(c.dinesh, backend, ApplicationStatus.IN_REVIEW, 2);
        apply(c.sachini, backend, ApplicationStatus.REJECTED, 3);
        apply(c.tharushi, frontend, ApplicationStatus.SHORTLISTED, 1);
        apply(c.sachini, frontend, ApplicationStatus.APPLIED, 4);
        apply(c.aadhil, devops, ApplicationStatus.SHORTLISTED, 2);
        apply(c.hiruni, qa, ApplicationStatus.SHORTLISTED, 1);
        apply(c.tharushi, qa, ApplicationStatus.APPLIED, 2);
        apply(c.kavindya, designer, ApplicationStatus.SHORTLISTED, 3);
        apply(c.nuwan, intern, ApplicationStatus.IN_REVIEW, 1);
        apply(c.sachini, intern, ApplicationStatus.APPLIED, 2);
        apply(c.yohan, analyst, ApplicationStatus.IN_REVIEW, 3);
        apply(c.shalini, writer, ApplicationStatus.SHORTLISTED, 4);

        finishLifecycles(lumora);
    }

    // --------------------------------------------------------- Serendib Cloud

    private void seedSerendib(Candidates c) {
        Company serendib = company("Serendib Cloud Labs", "serendib-health",
                "Ruwan", "Abeysekera", "ruwan.abeysekera@serendibhealth.test");
        tenantService.updateProfile(serendib.tenantId, new UpdateCompanyProfileRequest(
                "Serendib Cloud Labs",
                "Resilient cloud infrastructure and security engineering",
                INDUSTRY_IT, "Public limited company", SIZE_201_500, 2016,
                "Serendib Cloud Labs builds managed Kubernetes platforms, zero-trust security controls, "
                        + "and observability tooling for enterprises across South Asia. Our engineering teams "
                        + "in Colombo and Kandy keep mission-critical SaaS workloads fast, reliable, and compliant.",
                "To make cloud reliability and security simple for every engineering team.",
                "To be the cloud platform engineering partner Sri Lankan tech companies trust most.",
                "Serendib Cloud Labs PLC", "PQ 2291",
                TIMEZONE_COLOMBO, LKR, LANG_ENGLISH,
                "hello@serendibhealth.test", "careers@serendibhealth.test", "+94 11 268 9900", null,
                "https://serendibhealth.test", null, null, null, null,
                COLOMBO_CITY, PROVINCE_WESTERN, "00500", SRI_LANKA,
                List.of(BENEFIT_HEALTH_INSURANCE, BENEFIT_PAID_LEAVE, "PARENTAL_LEAVE", BENEFIT_TRAINING, BENEFIT_MEALS, BENEFIT_TRANSPORT),
                List.of("Colombo 05", "Kandy"),
                List.of("Cloud Reliability", "Security", "Platform Support", "Developer Relations", "Databases", "Systems"),
                List.of("Education")));
        // Reviewers see applications without names until a shortlist.
        tenantService.updateSettings(serendib.tenantId, new UpdateTenantSettingsRequest(true, false, true));

        UUID priyanka = member(serendib, SystemRole.RECRUITER, "Priyanka", "Nadarajah",
                "priyanka.nadarajah@serendibhealth.test");
        UUID hashan = member(serendib, SystemRole.INTERVIEWER, "Hashan", "Weerasekara",
                "hashan.weerasekara@serendibhealth.test");
        TenantRole panel = customRole(serendib, "Architecture Panel",
                "Senior engineers who review applicants and sit on interview panels.",
                Permission.APPLICATIONS_VIEW_ALL, Permission.INTERVIEWS_CONDUCT);
        UUID malini = member(serendib, panel, "Malini", "Rodrigo", "malini.rodrigo@serendibhealth.test");
        UUID sanduni = member(serendib, SystemRole.RECRUITER, "Sanduni", "Karunaratne", CONSULTANT_EMAIL);

        template(serendib, "Platform hiring",
                "Systems screen, an architecture panel and a hands-on troubleshooting lab.", 80, 55, false,
                stage(StageType.POST_APPLICATION, STAGE_APP_RECEIVED, null),
                stage(StageType.SCREENING, "Systems and security screen", null),
                stage(StageType.INTERVIEW, "Architecture panel", 70),
                stage(StageType.INTERVIEW, "Troubleshooting lab", 75),
                stage(StageType.ONBOARD, STAGE_OFFER_ONBOARDING, null));

        List<String> cloudPerks = List.of(BENEFIT_HEALTH_INSURANCE, BENEFIT_PAID_LEAVE, "PARENTAL_LEAVE", BENEFIT_TRAINING, BENEFIT_MEALS);
        List<WeekDay> rota = List.of(WeekDay.MON, WeekDay.TUE, WeekDay.WED, WeekDay.THU, WeekDay.FRI,
                WeekDay.SAT, WeekDay.SUN);

        Posted sre = post(serendib, priyanka, DemoVacancy.live("Site Reliability Engineer (SRE)", 5)
                .in("Cloud Reliability", LOC_COLOMBO_05).openings(3)
                .as(EmploymentType.FULL_TIME, WorkplaceType.ON_SITE).closesInDays(25)
                .about("Keep multi-region Kubernetes clusters and payment workloads reliable 24/7.",
                        "You will partner with platform squads on SLOs, automated failover, incident response, "
                                + "observability pipelines, and Terraform infrastructure governance.")
                .responsibilities(
                        "Manage Kubernetes EKS clusters, Prometheus alerts, and Grafana SLO dashboards",
                        "Automate infrastructure provisioning and rollback workflows with Terraform",
                        "Lead on-call incident triage and blameless postmortems")
                .skills(List.of(SKILL_KUBERNETES, SKILL_TERRAFORM, "AWS", SKILL_LINUX, "Observability"),
                        List.of("Prometheus", "Grafana", "Argo CD"))
                .tools(SKILL_DOCKER, "Git", SKILL_JENKINS, SKILL_TERRAFORM, SKILL_KUBERNETES)
                .experience(3, DEGREE_IT)
                .certifications("Certified Kubernetes Administrator (preferred)")
                .languages(LANG_ENGLISH, "Sinhala", "Tamil")
                .pays(LKR, 320_000, 480_000L, PayPeriod.MONTHLY).benefits(cloudPerks)
                .schedule(rota, "On-call rotating shifts", ShiftType.ROTATING, 40).pipeline("STANDARD")
                .screening("Describe a production outage you helped resolve.", NOTICE)
                .recruitedBy(priyanka, hashan).withTeamMembers(malini));

        Posted security = post(serendib, priyanka, DemoVacancy.live("Cloud Security Architect", 11)
                .in("Security", LOC_COLOMBO_05)
                .as(EmploymentType.FULL_TIME, WorkplaceType.HYBRID).closesInDays(40)
                .about("Lead zero-trust cloud security and compliance across our SaaS estate.",
                        "You will own IAM architecture, Kubernetes hardening, threat modeling, SIEM detection, "
                                + "and ISO 27001 / SOC 2 security readiness across engineering teams.")
                .responsibilities(
                        "Design least-privilege IAM, KMS encryption, and Zero Trust network boundaries",
                        "Review architecture threat models and CI/CD SAST/DAST gates",
                        "Guide ISO 27001 audits and lead security incident simulations")
                .skills(List.of("AWS Security", "Zero Trust", "IAM", "Kubernetes Security", "Threat Modeling"),
                        List.of("SIEM", SKILL_TERRAFORM, "ISO 27001", "OWASP"))
                .experience(7, DEGREE_IT)
                .certifications("CISSP or AWS Certified Security - Specialty")
                .pipeline("EXECUTIVE")
                .screening("Which cloud security certifications do you hold?")
                .recruitedBy(priyanka, null).withTeamMembers(hashan));

        Posted devAdvocate = post(serendib, sanduni, DemoVacancy.live("Developer Advocate – Cloud", 8)
                .in("Developer Relations", "Kandy, Sri Lanka").industry("Education")
                .as(EmploymentType.PART_TIME, WorkplaceType.REMOTE).closesInDays(18)
                .about("Create tutorials, OpenAPI guides, and workshops for cloud developers.",
                        "You will translate complex platform capabilities into clear documentation, "
                                + "hands-on lab guides, and developer onboarding content.")
                .responsibilities(
                        "Author OpenAPI specs, quickstart guides, and Markdown docs-as-code tutorials",
                        "Run online developer workshops and gather API feedback",
                        "Maintain release notes and sample starter repositories")
                .skills(List.of("Technical Writing", "OpenAPI", SKILL_REST_APIS, "Markdown", "Git"),
                        List.of("Cloud Computing", "Developer Education"))
                .experience(2, "BSc in Computing, IT or equivalent experience")
                .pays(LKR, 150_000, 220_000L, PayPeriod.MONTHLY).benefits(cloudPerks)
                .schedule(List.of(WeekDay.MON, WeekDay.TUE, WeekDay.THU, WeekDay.SAT), "8:00 AM – 4:00 PM",
                        ShiftType.DAY, 32)
                .recruitedBy(sanduni, null));

        Posted support = post(serendib, priyanka, DemoVacancy.live("Platform Support Engineer", 13)
                .in("Platform Support", LOC_COLOMBO_05)
                .as(EmploymentType.FULL_TIME, WorkplaceType.HYBRID).closesInDays(16)
                .about("Troubleshoot customer API, container, and Linux deployment tickets.",
                        "You will reproduce issues, inspect logs and metrics, coordinate fixes with platform "
                                + "engineers, and build automation scripts for recurring tasks.")
                .responsibilities(
                        "Investigate Docker, Linux, and REST API incidents reported by customers",
                        "Write Python and Bash diagnostic helpers to speed up triage",
                        "Document runbooks and escalation steps in Git")
                .skills(List.of(SKILL_LINUX, SKILL_DOCKER, SKILL_REST_APIS, "Troubleshooting", "Git"),
                        List.of(SKILL_PYTHON, "AWS", "SQL"))
                .experience(2, DEGREE_IT)
                .pays(LKR, 200_000, 290_000L, PayPeriod.MONTHLY).benefits(cloudPerks)
                .recruitedBy(priyanka, null));

        post(serendib, priyanka, DemoVacancy.draft("Database Reliability Engineer", 1)
                .in("Databases", LOC_COLOMBO_05)
                .about("Scale PostgreSQL clusters, backups, replication, and query tuning.", ""));
        Posted sysAdmin = post(serendib, priyanka, DemoVacancy.closed("Junior Systems Administrator", 29)
                .in("Systems", LOC_COLOMBO_05)
                .as(EmploymentType.FULL_TIME, WorkplaceType.ON_SITE).closesInDays(5)
                .about("Maintain developer laptops, Linux servers, VPN access, and office networks.",
                        "Entry-level IT systems role managing access controls and server patching.")
                .responsibilities("Manage Linux patching and backups", "Handle IAM onboarding and hardware setup")
                .skills(List.of(SKILL_LINUX, "Networking", "Git"), List.of(SKILL_DOCKER))
                .experience(1, "BSc or diploma in Information Technology")
                .pays(LKR, 110_000, 150_000L, PayPeriod.MONTHLY)
                .recruitedBy(priyanka, null));

        apply(c.aadhil, sre, ApplicationStatus.SHORTLISTED, 1);
        apply(c.nuwan, sre, ApplicationStatus.REJECTED, 2);
        apply(c.shalini, devAdvocate, ApplicationStatus.IN_REVIEW, 1);
        apply(c.nuwan, support, ApplicationStatus.APPLIED, 3);
        apply(c.consultant, security, ApplicationStatus.IN_REVIEW, 2);
        apply(c.yohan, sysAdmin, ApplicationStatus.REJECTED, 2);

        finishLifecycles(serendib);
    }

    // ------------------------------------------------------ Harbourline Digital

    private void seedHarbourline(Candidates c) {
        Company harbourline = company("Harbourline Digital", "harbourline",
                "Imran", "Marikar", "imran.marikar@harbourline.test");
        tenantService.updateProfile(harbourline.tenantId, new UpdateCompanyProfileRequest(
                "Harbourline Digital",
                "Commerce platforms, APIs, and logistics software",
                INDUSTRY_IT, "Private limited company", SIZE_201_500, 2018,
                "Harbourline Digital builds high-volume e-commerce storefronts, payment gateways, and "
                        + "real-time dispatch APIs for retail brands across Sri Lanka. Our product teams "
                        + "ship Node.js, React, PostgreSQL, and cloud-native services weekly.",
                "To give every online merchant fast, dependable commerce technology.",
                "To be South Asia's leading engineering team for digital commerce platforms.",
                "Harbourline Digital (Private) Limited", "PV 87310",
                TIMEZONE_COLOMBO, LKR, LANG_ENGLISH,
                "hello@harbourline.test", "careers@harbourline.test", "+94 11 252 3400", null,
                "https://harbourline.test", null, null, null, null,
                COLOMBO_CITY, PROVINCE_WESTERN, "01500", SRI_LANKA,
                List.of(BENEFIT_TRANSPORT, BENEFIT_MEALS, BENEFIT_HEALTH_INSURANCE, BENEFIT_PERFORMANCE_BONUS, BENEFIT_PAID_LEAVE),
                List.of("Colombo 15 (headquarters)", "Katunayake", "Kurunegala"),
                List.of(DEPT_ENGINEERING, DEPT_API_PLATFORM, "Data Engineering", "QA & Support", "Mobile"),
                List.of("Retail & E-commerce")));

        UUID chamari = member(harbourline, SystemRole.RECRUITER, "Chamari", "Dissanayake",
                "chamari.dissanayake@harbourline.test");
        UUID roshan = member(harbourline, SystemRole.INTERVIEWER, "Roshan", "de Silva",
                "roshan.desilva@harbourline.test");
        UUID sanduni = member(harbourline, SystemRole.INTERVIEWER, "Sanduni", "Karunaratne", CONSULTANT_EMAIL);

        template(harbourline, "Digital engineering hiring",
                "A technical screen and one architecture interview with the engineering lead.", 70, 50, false,
                stage(StageType.POST_APPLICATION, STAGE_APP_RECEIVED, null),
                stage(StageType.SCREENING, "Recruiter tech screen", null),
                stage(StageType.INTERVIEW, "Engineering interview", 60),
                stage(StageType.ONBOARD, STAGE_OFFER_ONBOARDING, null));

        List<String> perks = List.of(BENEFIT_TRANSPORT, BENEFIT_MEALS, BENEFIT_HEALTH_INSURANCE, BENEFIT_PERFORMANCE_BONUS);
        List<WeekDay> sixDays = List.of(WeekDay.MON, WeekDay.TUE, WeekDay.WED, WeekDay.THU, WeekDay.FRI,
                WeekDay.SAT);

        Posted fullStack = post(harbourline, chamari, DemoVacancy.live("Full-Stack Engineer (Node.js & React)", 2)
                .in(DEPT_ENGINEERING, "Colombo 15, Sri Lanka").openings(3)
                .as(EmploymentType.FULL_TIME, WorkplaceType.HYBRID).closesInDays(22)
                .about("Build multi-tenant e-commerce APIs and merchant dashboards in Node.js and React.",
                        "You will ship end-to-end features across NestJS/Express APIs, PostgreSQL, Redis, "
                                + "RabbitMQ events, and React TypeScript frontends.")
                .responsibilities(
                        "Develop Node.js, NestJS, and REST/GraphQL commerce APIs",
                        "Build responsive merchant dashboards in React and TypeScript",
                        "Containerize services with Docker Compose and write automated tests")
                .skills(List.of("Node.js", "React", "TypeScript", SKILL_POSTGRESQL, SKILL_REST_APIS),
                        List.of("NestJS", SKILL_REDIS, "RabbitMQ", SKILL_DOCKER))
                .experience(3, DEGREE_IT)
                .languages(LANG_ENGLISH, "Sinhala")
                .pays(LKR, 320_000, 460_000L, PayPeriod.MONTHLY).benefits(perks)
                .schedule(sixDays, "8:30 AM – 5:30 PM", ShiftType.DAY, 45).pipeline("STANDARD")
                .screening(RIGHT_TO_WORK, NOTICE)
                .recruitedBy(chamari, roshan).withTeamMembers(sanduni));

        Posted engManager = post(harbourline, chamari, DemoVacancy.live("API Platform Engineering Lead", 10)
                .in(DEPT_API_PLATFORM, "Colombo 15, Sri Lanka")
                .as(EmploymentType.FULL_TIME, WorkplaceType.HYBRID).closesInDays(30)
                .about("Lead the backend engineers building high-volume payment and order APIs.",
                        "You will own reliability, API design, database scaling, and engineering growth "
                                + "across two backend squads.")
                .responsibilities(
                        "Architect scalable PostgreSQL-backed REST microservices and webhooks",
                        "Coach backend engineers through design reviews and hiring",
                        "Improve deployment safety, rate limiting, and observability")
                .skills(List.of("Java", SKILL_SPRING_BOOT, SKILL_POSTGRESQL, SKILL_MICROSERVICES, "Technical Leadership"),
                        List.of(SKILL_KAFKA, SKILL_REDIS, "AWS"))
                .experience(6, DEGREE_IT)
                .pays(LKR, 500_000, 680_000L, PayPeriod.MONTHLY).benefits(perks)
                .pipeline("EXECUTIVE")
                .recruitedBy(chamari, roshan));

        Posted apiEngineer = post(harbourline, chamari, DemoVacancy.live("E-commerce API Engineer", 6)
                .in(DEPT_API_PLATFORM, "Katunayake, Sri Lanka").industry("Retail & E-commerce")
                .as(EmploymentType.FULL_TIME, WorkplaceType.HYBRID).closesInDays(19)
                .about("Build checkout, payment-gateway, and courier-tracking APIs for online retail.",
                        "You will integrate Stripe/PayHere webhooks, Redis caching, RabbitMQ queues, and "
                                + "PostgreSQL order ledgers with high availability.")
                .responsibilities(
                        "Implement idempotent payment webhooks and order state APIs",
                        "Tune PostgreSQL queries and Redis caching for flash-sale peaks",
                        "Collaborate with frontend teams on API contracts")
                .skills(List.of("Node.js", SKILL_REST_APIS, SKILL_POSTGRESQL, SKILL_REDIS, "Payment Integration"),
                        List.of("NestJS", "RabbitMQ", SKILL_DOCKER))
                .experience(3, DEGREE_IT)
                .pays(LKR, 280_000, 400_000L, PayPeriod.MONTHLY).benefits(perks)
                .recruitedBy(chamari, null));

        Posted techSupport = post(harbourline, chamari, DemoVacancy.live("Technical QA & Release Support", 1)
                .in("QA & Support", "Colombo 01, Sri Lanka").openings(2)
                .as(EmploymentType.TEMPORARY, WorkplaceType.ON_SITE).closesInDays(12)
                .about("Six-month role running API regression tests and peak-season release checks.",
                        "You will execute Postman/Cypress smoke suites, log reproducible bugs, and assist "
                                + "engineers during high-traffic retail campaigns.")
                .responsibilities("Run automated Postman and Cypress regression suites",
                        "Triage production checkout defects and verify hotfixes")
                .skills(List.of("API Testing", "Postman", "Cypress", "Bug Triage"), List.of("SQL", "Selenium"))
                .experience(1, "BSc or diploma in IT or Software Engineering")
                .pays(LKR, 1_500, 2_000L, PayPeriod.HOURLY)
                .recruitedBy(chamari, null));

        post(harbourline, chamari, DemoVacancy.draft("Data Platform Engineer", 1)
                .in("Data Engineering", "Kurunegala, Sri Lanka")
                .about("Build SQL, dbt, and Python ETL pipelines for merchant analytics.", ""));

        apply(c.dinesh, fullStack, ApplicationStatus.SHORTLISTED, 1);
        apply(c.shalini, fullStack, ApplicationStatus.APPLIED, 1);
        apply(c.dinesh, apiEngineer, ApplicationStatus.IN_REVIEW, 2);
        apply(c.hiruni, techSupport, ApplicationStatus.APPLIED, 0);
        apply(c.ashan, engManager, ApplicationStatus.SHORTLISTED, 3);

        finishLifecycles(harbourline);
    }

    // ------------------------------------------------------------ candidates

    private Candidates candidates() {
        return new Candidates(
                candidate("Ashan Gunasekara", "ashan.gunasekara@mail.test", "199214503217",
                        "27 Flower Road, Colombo 07", "+94 77 312 4587", true),
                candidate("Tharushi Perera", "tharushi.perera@mail.test", "975621458V",
                        "14/3 Temple Lane, Nugegoda", "+94 71 455 2390", true),
                candidate("Mohamed Aadhil", "mohamed.aadhil@mail.test", "199506702934",
                        "88 Marine Drive, Colombo 06", "+94 76 220 9184", false),
                candidate("Kavindya Silva", "kavindya.silva@mail.test", "199872301856",
                        "5 Lake Crescent, Kandy", "+94 70 318 7752", true),
                candidate("Shalini Ramanathan", "shalini.ramanathan@mail.test", "966051247V",
                        "102 Station Road, Wellawatte, Colombo 06", "+94 77 640 1123", true),
                candidate("Nuwan Jayawardena", "nuwan.jayawardena@mail.test", "912340876V",
                        "61 Hospital Road, Kalubowila", "+94 72 509 6631", false),
                candidate("Sachini Dias", "sachini.dias@mail.test", "199981204563",
                        "9 Peradeniya Road, Kandy", "+94 75 228 4410", false),
                candidate("Dinesh Kumar Rajendran", "dinesh.rajendran@mail.test", "198831004571",
                        "34 Negombo Road, Wattala", "+94 77 873 2245", true),
                candidate("Hiruni Wijesinghe", "hiruni.wijesinghe@mail.test", "200265409812",
                        "21 University Avenue, Moratuwa", "+94 71 990 3418", true),
                candidate("Yohan Fernando", "yohan.fernando@mail.test", "199019807345",
                        "7 Church Street, Negombo", "+94 76 412 8853", false),
                candidate("Sanduni Karunaratne", CONSULTANT_EMAIL, "199357803219",
                        "16 Park Road, Colombo 05", "+94 77 155 9032", false));
    }

    // =============================================================== helpers

    /** A company with its default roles and its Owner, as registration creates them. */
    private Company company(String name, String subdomain, String ownerFirst, String ownerLast, String ownerEmail) {
        UUID tenantId = tenantService.createTenant(name, subdomain).id();
        Map<SystemRole, TenantRole> roles = tenantRoleService.provisionDefaultRoles(tenantId);
        Company company = new Company(tenantId, roles, null);
        UUID ownerId = member(company, roles.get(SystemRole.OWNER), ownerFirst, ownerLast, ownerEmail);
        return new Company(tenantId, roles, ownerId);
    }

    private UUID member(Company company, SystemRole role, String first, String last, String email) {
        return member(company, company.roles.get(role), first, last, email);
    }

    private UUID member(Company company, TenantRole role, String first, String last, String email) {
        return userRepository.save(new User(company.tenantId, role, tenantRoleService.legacyRoleFor(role),
                email, passwordHash, first, last, UserStatus.ACTIVE)).getId();
    }

    /** Invited but not yet accepted: shows as pending on the team screen. */
    private void invited(Company company, SystemRole role, String first, String last, String email) {
        TenantRole tenantRole = company.roles.get(role);
        User invitee = userRepository.save(new User(company.tenantId, tenantRole,
                tenantRoleService.legacyRoleFor(tenantRole), email, "!invited", first, last, UserStatus.INVITED));
        invitationTokenRepository.save(new InvitationToken(invitee.getId(),
                SecureTokens.sha256(SecureTokens.generate()), Instant.now().plus(Duration.ofDays(6))));
    }

    /** Created by the Owner through the role service, so it appears in the audit trail. */
    private TenantRole customRole(Company company, String name, String description, Permission... permissions) {
        List<String> keys = Arrays.stream(permissions).map(Permission::key).toList();
        UUID roleId = tenantRoleService.createRole(company.tenantId, company.ownerId,
                new RoleRequest(name, description, keys, null)).id();
        return tenantRoleRepository.findByIdAndTenantId(roleId, company.tenantId).orElseThrow();
    }

    private void template(Company company, String name, String description, int auto, int manual,
                          boolean idealMatching, PipelineStageRequest... stages) {
        List<PipelineStageRequest> positioned = new ArrayList<>();
        for (int i = 0; i < stages.length; i++) {
            positioned.add(new PipelineStageRequest(i, stages[i].stageType(), stages[i].name(), stages[i].benchmark()));
        }
        UUID id = pipelineTemplateService.create(company.tenantId, company.ownerId,
                new PipelineTemplateRequest(name, description, auto, manual, idealMatching, false, positioned)).id();
        hiringTemplates.putIfAbsent(company.tenantId, id);
    }

    private static PipelineStageRequest stage(StageType type, String name, Integer benchmark) {
        return new PipelineStageRequest(0, type, name, benchmark);
    }

    private UUID candidate(String fullName, String email, String nic, String address, String phone,
                           boolean inTalentPool) {
        Candidate candidate = new Candidate(email, passwordHash, fullName,
                CandidateNicValidator.normalizeAndValidate(nic), address, phone, UserStatus.ACTIVE);
        candidate.setInTalentPool(inTalentPool);
        UUID candidateId = candidateRepository.save(candidate).getId();
        candidateCvSeeder.seedActiveCv(candidateId, fullName, email);
        return candidateId;
    }

    /**
     * Files the vacancy as {@code actor}, staffs it, and publishes it unless it
     * is to stay a draft. Closing and archiving wait until its applications
     * are in ({@link #finishLifecycles}).
     */
    private Posted post(Company company, UUID actor, DemoVacancy advert) {
        VacancyViewer viewer = new VacancyViewer(company.tenantId, actor, true);
        UUID id = vacancyService.create(viewer, advert.toRequest(today, hiringTemplates.get(company.tenantId))).id();
        if (!advert.team.isEmpty()) {
            hiringTeamService.replace(viewer, id, new HiringTeamRequest(advert.team));
        }
        if (advert.finalStatus != VacancyStatus.DRAFT) {
            // Publishing needs every interview round staffed.
            staffInterviewRounds(viewer, id, advert, actor);
            defineScorecards(viewer, id);
            vacancyService.publish(viewer, id);
        }
        Posted vacancy = new Posted(id, company.tenantId, viewer, advert.finalStatus, advert.daysAgo);
        posted.add(vacancy);
        return vacancy;
    }

    /**
     * Puts up to two of the people working on the vacancy on each of its
     * interview panels: its recruiter, hiring manager and hiring team, then
     * whoever filed it.
     */
    private void staffInterviewRounds(VacancyViewer viewer, UUID vacancyId, DemoVacancy advert, UUID actor) {
        Set<UUID> people = new LinkedHashSet<>();
        Stream.concat(Stream.of(advert.recruiter, advert.hiringManager), advert.team.stream())
                .filter(Objects::nonNull)
                .forEach(people::add);
        people.add(actor);
        List<UUID> chosen = people.stream().limit(2).toList();
        List<InterviewPanelRequest> panels = interviewPanelService.get(viewer, vacancyId).stream()
                .map(InterviewPanelResponse::position)
                .map(position -> new InterviewPanelRequest(position, chosen.size(), chosen))
                .toList();
        if (!panels.isEmpty()) {
            interviewPanelService.replace(viewer, vacancyId, panels);
        }
    }

    /** Nobody can be shortlisted into an interview round before its scorecard is defined. */
    private void defineScorecards(VacancyViewer viewer, UUID vacancyId) {
        ScorecardRequest scorecard = new ScorecardRequest(List.of(
                new ScorecardRequest.Criterion("Role knowledge", "Depth in the skills the vacancy asks for.", null),
                new ScorecardRequest.Criterion("Problem solving", "How they break down an unfamiliar problem.", null),
                new ScorecardRequest.Criterion("Communication", "Clear, structured answers.", null)));
        scorecardService.list(viewer, vacancyId)
                .forEach(round -> scorecardService.replace(viewer, vacancyId, round.stageId(), scorecard));
    }

    private void apply(UUID candidateId, Posted vacancy, ApplicationStatus status, int daysAfterPublishing) {
        UUID applicationId = applicationService.submit(candidateId, vacancy.id.toString()).id();
        if (status != ApplicationStatus.APPLIED) {
            // Seeded as the vacancy's creator, who sees every applicant in the company.
            ApplicantViewer seeder = new ApplicantViewer(vacancy.tenantId, vacancy.viewer.userId(), true);
            applicationService.updateStatus(seeder, applicationId, new UpdateApplicationStatusRequest(status));
        }
        applied.add(new Applied(applicationId, vacancy, daysAfterPublishing));
    }

    private void finishLifecycles(Company company) {
        for (Posted vacancy : posted) {
            if (!vacancy.tenantId.equals(company.tenantId)) {
                continue;
            }
            if (vacancy.finalStatus == VacancyStatus.CLOSED || vacancy.finalStatus == VacancyStatus.ARCHIVED) {
                vacancyService.close(vacancy.viewer, vacancy.id);
            }
            if (vacancy.finalStatus == VacancyStatus.ARCHIVED) {
                vacancyService.archive(vacancy.viewer, vacancy.id);
            }
        }
    }

    /**
     * Everything above happened "now". Spread it out: each vacancy was filed
     * {@code daysAgo} days ago and went live a day later; a closed one closed
     * a week after that; applications arrived in the days after publishing,
     * and were decided on a day after they arrived.
     */
    private void backdate(Instant now) {
        for (Posted vacancy : posted) {
            Instant created = now.minus(Duration.ofDays(vacancy.daysAgo)).minus(Duration.ofHours(3));
            Instant published = created.plus(Duration.ofDays(1));
            Instant closed = published.plus(Duration.ofDays(7));
            Instant archived = closed.plus(Duration.ofDays(14));
            jdbc.update("""
                    UPDATE job_vacancies
                    SET created_at = ?, updated_at = ?,
                        published_at = CASE WHEN published_at IS NULL THEN NULL ELSE CAST(? AS timestamptz) END,
                        closed_at = CASE WHEN closed_at IS NULL THEN NULL ELSE CAST(? AS timestamptz) END,
                        archived_at = CASE WHEN archived_at IS NULL THEN NULL ELSE CAST(? AS timestamptz) END
                    WHERE id = ?
                    """,
                    ts(created), ts(earliest(now, vacancy.finalStatus == VacancyStatus.DRAFT ? created : published)),
                    ts(earliest(now, published)), ts(earliest(now, closed)), ts(earliest(now, archived)),
                    vacancy.id);
        }
        for (Applied application : applied) {
            Instant published = now.minus(Duration.ofDays(application.vacancy.daysAgo)).plus(Duration.ofHours(21));
            Instant at = earliest(now, published.plus(Duration.ofDays(application.daysAfterPublishing))
                    .plus(Duration.ofHours(2)));
            Instant decided = earliest(now, at.plus(Duration.ofDays(1)));
            jdbc.update("""
                    UPDATE applications
                    SET created_at = ?, updated_at = ?,
                        decided_at = CASE WHEN decided_at IS NULL THEN NULL ELSE CAST(? AS timestamptz) END
                    WHERE id = ?
                    """, ts(at), ts(at), ts(decided), application.id);
            // Its history tells the same dates: submitted then, decided on a day later.
            jdbc.update("""
                    UPDATE application_stage_events
                    SET created_at = CASE WHEN event_type = 'SUBMITTED' THEN CAST(? AS timestamptz)
                                          ELSE CAST(? AS timestamptz) END
                    WHERE application_id = ?
                    """, ts(at), ts(decided), application.id);
            // So do the notifications about it. What happened days ago has been read.
            jdbc.update("""
                    UPDATE in_app_notifications
                    SET created_at = told.at,
                        read_at = CASE WHEN told.at < CAST(? AS timestamptz) THEN told.at END
                    FROM (SELECT id, CASE WHEN type = 'NEW_APPLICATION' THEN CAST(? AS timestamptz)
                                          ELSE CAST(? AS timestamptz) END AS at
                          FROM in_app_notifications WHERE application_id = ?) told
                    WHERE in_app_notifications.id = told.id
                    """, ts(now.minus(Duration.ofDays(3))), ts(at), ts(decided), application.id);
        }
    }

    private static Instant earliest(Instant a, Instant b) {
        return a.isBefore(b) ? a : b;
    }

    private static Timestamp ts(Instant instant) {
        return Timestamp.from(instant);
    }

    // ================================================================= types

    private record Company(UUID tenantId, Map<SystemRole, TenantRole> roles, UUID ownerId) {
    }

    private record Posted(UUID id, UUID tenantId, VacancyViewer viewer, VacancyStatus finalStatus, int daysAgo) {
    }

    private record Applied(UUID id, Posted vacancy, int daysAfterPublishing) {
    }

    private record Candidates(UUID ashan, UUID tharushi, UUID aadhil, UUID kavindya, UUID shalini,
                              UUID nuwan, UUID sachini, UUID dinesh, UUID hiruni, UUID yohan,
                              UUID consultant) {
    }
}
