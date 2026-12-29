package com.talentpipe.job.service;

import static com.talentpipe.job.VacancyFixtures.NOW;
import static com.talentpipe.job.VacancyFixtures.TODAY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.talentpipe.auth.dto.MemberSummary;
import com.talentpipe.auth.service.UserDirectoryService;
import com.talentpipe.common.exception.BusinessRuleException;
import com.talentpipe.common.exception.ConcurrentUpdateException;
import com.talentpipe.common.exception.InvalidRequestException;
import com.talentpipe.common.exception.ResourceNotFoundException;
import com.talentpipe.common.util.HtmlSanitizer;
import com.talentpipe.job.VacancyFixtures;
import com.talentpipe.job.dto.IdealMatchingRequest;
import com.talentpipe.job.dto.InterviewPanelRequest;
import com.talentpipe.job.dto.JobVacancyRequest;
import com.talentpipe.job.dto.JobVacancyResponse;
import com.talentpipe.job.dto.MatchingCriterionRequest;
import com.talentpipe.job.dto.VacancyFeaturesRequest;
import com.talentpipe.job.entity.JobScreeningCriteria;
import com.talentpipe.job.entity.JobStage;
import com.talentpipe.job.entity.JobStageInterviewer;
import com.talentpipe.job.entity.JobStagePanel;
import com.talentpipe.job.entity.JobVacancy;
import com.talentpipe.job.entity.MatchingCategory;
import com.talentpipe.job.entity.MatchingRequirement;
import com.talentpipe.job.entity.ScreeningThresholds;
import com.talentpipe.job.entity.VacancyStatus;
import com.talentpipe.job.mapper.JobVacancyMapper;
import com.talentpipe.job.validator.JobVacancyMemberValidator;
import com.talentpipe.job.validator.JobVacancyPublishValidator;
import com.talentpipe.job.validator.JobVacancyShapeValidator;
import com.talentpipe.job.repository.JobScreeningCriteriaRepository;
import com.talentpipe.job.repository.JobStageInterviewerRepository;
import com.talentpipe.job.repository.JobStagePanelRepository;
import com.talentpipe.job.repository.JobStageRepository;
import com.talentpipe.job.repository.JobVacancyRepository;
import com.talentpipe.job.repository.VacancyStatusCount;
import com.talentpipe.pipeline.PipelineTemplateFixtures;
import com.talentpipe.pipeline.entity.PipelineTemplateStatus;
import com.talentpipe.pipeline.entity.StageType;
import com.talentpipe.pipeline.service.PipelineTemplateService;
import com.talentpipe.tenant.dto.TenantSettingsResponse;
import com.talentpipe.tenant.service.TenantService;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Unit tests for {@link JobVacancyService}. Pure Mockito — no Spring context.
 *
 * <p>Only the edges are mocked: the repository, the clock and the user
 * directory. The normalizer, the content rules, the mapper and the entity are
 * the real ones, so a test here exercises a use case the way production runs
 * it, state machine included.</p>
 */
@ExtendWith(MockitoExtension.class)
class JobVacancyServiceTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID OTHER_TENANT = UUID.randomUUID();
    private static final UUID ACTOR = UUID.randomUUID();

    /** An Owner or Recruiter: sees every vacancy in the company and may publish. */
    private static final VacancyViewer VIEWER = new VacancyViewer(TENANT, ACTOR, true, true);

    /** Someone whose role lacks jobs.view.all: sees only the vacancies they work on. */
    private static final VacancyViewer WORKER = new VacancyViewer(TENANT, ACTOR, false);

    @Mock
    private JobVacancyRepository repository;

    @Mock
    private VacancyCalendar calendar;

    @Mock
    private UserDirectoryService userDirectory;

    @Mock
    private VacancyHiringTeamService hiringTeam;

    @Mock
    private VacancyIndustryPolicy industryPolicy;

    @Mock
    private TenantService tenantService;

    @Mock
    private PipelineTemplateService templates;

    @Mock
    private JobStageRepository stageRepository;

    @Mock
    private JobStagePanelRepository panelRepository;

    @Mock
    private JobStageInterviewerRepository interviewerRepository;

    @Mock
    private JobScreeningCriteriaRepository criteriaRepository;

    @Mock
    private ApplicationEventPublisher events;

    @Captor
    private ArgumentCaptor<JobVacancy> savedVacancy;

    @Captor
    private ArgumentCaptor<List<JobStage>> savedStages;

    @Captor
    private ArgumentCaptor<Pageable> pageable;

    private JobVacancyService service;

    /** What {@code stageRepository} was asked to store, by vacancy. */
    private final Map<UUID, List<JobStage>> copiedStages = new HashMap<>();

    /** Who interviews in the sample template's one interview round (position 2). */
    private static final UUID INTERVIEWER = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        VacancyAccess access = new VacancyAccess(repository);
        JobVacancyMapper mapper = new JobVacancyMapper();
        service = new JobVacancyService(
                repository,
                access,
                hiringTeam,
                industryPolicy,
                new VacancyContentNormalizer(new HtmlSanitizer()),
                new JobVacancyShapeValidator(),
                new JobVacancyPublishValidator(),
                new JobVacancyMemberValidator(userDirectory),
                calendar,
                userDirectory,
                tenantService,
                new PipelineSnapshotServiceImpl(templates, stageRepository, access, mapper),
                new InterviewPanelService(access, stageRepository, panelRepository, interviewerRepository,
                        userDirectory),
                new IdealMatchingService(access, criteriaRepository),
                mapper,
                events);

        // Every request is created from this template (80/70, blind mode off) unless a test says otherwise.
        lenient().when(templates.get(TENANT, VacancyFixtures.PIPELINE_TEMPLATE, true))
                .thenReturn(PipelineTemplateFixtures.sampleResponse(VacancyFixtures.PIPELINE_TEMPLATE));
        lenient().when(calendar.now()).thenReturn(NOW);
        lenient().when(calendar.today(TENANT)).thenReturn(TODAY);
        lenient().when(tenantService.getSettings(TENANT)).thenReturn(companySwitches(false, false));
        // Stages behave like a real save too: given ids, and read back by vacancy.
        lenient().when(stageRepository.saveAllAndFlush(any())).thenAnswer(invocation -> {
            List<JobStage> stages = invocation.getArgument(0);
            stages.forEach(stage -> {
                ReflectionTestUtils.setField(stage, "id", UUID.randomUUID());
                copiedStages.computeIfAbsent(stage.getJobId(), id -> new ArrayList<>()).add(stage);
            });
            return stages;
        });
        lenient().when(stageRepository.findAllByJobIdOrderByPositionAsc(any())).thenAnswer(invocation ->
                copiedStages.getOrDefault(invocation.<UUID>getArgument(0), List.of()));
        // Everyone a panel names is an active member unless a test says otherwise.
        lenient().when(userDirectory.activeStaffAmong(any(), anyCollection())).thenAnswer(invocation ->
                Set.copyOf(invocation.<Collection<UUID>>getArgument(1)));
        // Behave like a real save: hand the entity back, with an id if it is new.
        lenient().when(repository.saveAndFlush(any(JobVacancy.class))).thenAnswer(invocation -> {
            JobVacancy vacancy = invocation.getArgument(0);
            return vacancy.getId() == null ? VacancyFixtures.persisted(vacancy) : vacancy;
        });
    }

    private JobVacancy stored(JobVacancy vacancy) {
        lenient().when(repository.findByIdAndTenantId(vacancy.getId(), TENANT)).thenReturn(Optional.of(vacancy));
        return vacancy;
    }

    // ------------------------------------------------------------------ create

    @Test
    void create_asDraft_storesADraftForTheCallersTenant() {
        JobVacancyRequest request = VacancyFixtures.complete().toRequest(VacancyStatus.DRAFT, null);

        JobVacancyResponse response = service.create(VIEWER, request);

        verify(repository).saveAndFlush(savedVacancy.capture());
        assertThat(savedVacancy.getValue().getTenantId()).isEqualTo(TENANT);
        assertThat(response.status()).isEqualTo(VacancyStatus.DRAFT);
        assertThat(response.publishedAt()).isNull();
        assertThat(response.title()).isEqualTo("Senior Backend Engineer");
    }

    @Test
    void create_asDraft_acceptsAnEmptyVacancy_aDraftIsNeverValidatedForCompleteness() {
        JobVacancyRequest request = VacancyFixtures.blank().toRequest(VacancyStatus.DRAFT, null);

        JobVacancyResponse response = service.create(VIEWER, request);

        assertThat(response.status()).isEqualTo(VacancyStatus.DRAFT);
        assertThat(response.title()).isEmpty();
    }

    @Test
    void create_asPublished_withoutPublishPermission_isDenied() {
        VacancyViewer cannotPublish = new VacancyViewer(TENANT, ACTOR, true, false);
        JobVacancyRequest request = VacancyFixtures.complete().toRequest(VacancyStatus.PUBLISHED, null);

        assertThatThrownBy(() -> service.create(cannotPublish, request))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class)
                .hasMessageContaining("jobs.publish");
        verify(repository, never()).save(any());
    }

    @Test
    void create_asPublished_goesLiveInTheSameRequestWithPublishedAtSet() {
        JobVacancyRequest request = staffed(VacancyFixtures.complete().toRequest(VacancyStatus.PUBLISHED, null));

        JobVacancyResponse response = service.create(VIEWER, request);

        assertThat(response.status()).isEqualTo(VacancyStatus.PUBLISHED);
        assertThat(response.publishedAt()).isEqualTo(NOW);
    }

    @Test
    void create_asPublished_whenIncomplete_isRefusedAndNothingIsStored() {
        JobVacancyRequest request = VacancyFixtures.complete().jobSummary("")
                .toRequest(VacancyStatus.PUBLISHED, null);

        assertThatThrownBy(() -> service.create(VIEWER, request))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This vacancy can't be published yet: add a job summary.");

        verify(repository, never()).saveAndFlush(any());
    }

    @ParameterizedTest
    @EnumSource(value = VacancyStatus.class, names = {"CLOSED", "ARCHIVED"})
    void create_inAnyOtherStatus_isABadRequest(VacancyStatus status) {
        JobVacancyRequest request = VacancyFixtures.complete().toRequest(status, null);

        assertThatThrownBy(() -> service.create(VIEWER, request))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessage("A new vacancy can only be saved as a draft or published.");

        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void create_storesNormalizedContent() {
        JobVacancyRequest request = VacancyFixtures.complete()
                .title("  <b>Senior</b>   Engineer ").requiredSkills(List.of("Java", "java", " "))
                .toRequest(VacancyStatus.DRAFT, null);

        JobVacancyResponse response = service.create(VIEWER, request);

        assertThat(response.title()).isEqualTo("Senior Engineer");
        assertThat(response.requiredSkills()).containsExactly("Java");
    }

    @Test
    void create_markupOnlyTitle_cannotBePublished_becauseItNormalizesToNothing() {
        JobVacancyRequest request = staffed(VacancyFixtures.complete().title("<b></b>")
                .toRequest(VacancyStatus.PUBLISHED, null));

        assertThatThrownBy(() -> service.create(VIEWER, request))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This vacancy can't be published yet: add a job title.");
    }

    @Test
    void create_withARecruiterFromOutsideTheWorkspace_isRefused() {
        UUID outsider = UUID.randomUUID();
        when(userDirectory.isActiveMember(TENANT, outsider)).thenReturn(false);
        JobVacancyRequest request = VacancyFixtures.complete().assignedRecruiterId(outsider)
                .toRequest(VacancyStatus.DRAFT, null);

        assertThatThrownBy(() -> service.create(VIEWER, request))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("must be an active member of your workspace");

        verify(repository, never()).saveAndFlush(any());
    }

    // -------------------------------------------------------- create: pipeline

    @Test
    void create_putsTheVacancyOnItsTemplatesPipeline_withTheTemplatesSettings() {
        JobVacancyRequest request = VacancyFixtures.complete().toRequest(VacancyStatus.DRAFT, null);

        JobVacancyResponse response = service.create(VIEWER, request);

        assertThat(response.pipelineTemplateId()).isEqualTo(VacancyFixtures.PIPELINE_TEMPLATE);
        assertThat(response.pipelineTemplateName()).isEqualTo(VacancyFixtures.PIPELINE_TEMPLATE_NAME);
        assertThat(response.stageCount()).isEqualTo(4);
        assertThat(response.interviewRoundCount()).isEqualTo(1);
        assertThat(response.autoThreshold()).isEqualTo(80);
        assertThat(response.manualThreshold()).isEqualTo(70);
        assertThat(response.blindModeEnabled()).isFalse();
    }

    @Test
    void create_copiesTheTemplatesStagesOntoTheStoredVacancy_afterStoringIt() {
        JobVacancyRequest request = staffed(VacancyFixtures.complete().toRequest(VacancyStatus.PUBLISHED, null));

        JobVacancyResponse response = service.create(VIEWER, request);

        InOrder order = inOrder(repository, stageRepository);
        order.verify(repository).saveAndFlush(any(JobVacancy.class));
        order.verify(stageRepository).saveAllAndFlush(savedStages.capture());
        assertThat(savedStages.getValue())
                .hasSize(4)
                .allSatisfy(stage -> {
                    assertThat(stage.getJobId()).isEqualTo(response.id());
                    assertThat(stage.getTenantId()).isEqualTo(TENANT);
                });
        // The settings went in with the insert, so the version handed back is still the first one.
        assertThat(response.version()).isZero();
    }

    @Test
    void create_onAnArchivedTemplate_isRefused_andNeitherTheVacancyNorAnyStageIsStored() {
        when(templates.get(TENANT, VacancyFixtures.PIPELINE_TEMPLATE, true)).thenReturn(
                PipelineTemplateFixtures.templateResponse(VacancyFixtures.PIPELINE_TEMPLATE, 80, 70, false,
                        PipelineTemplateStatus.ARCHIVED));
        JobVacancyRequest request = VacancyFixtures.complete().toRequest(VacancyStatus.DRAFT, null);

        assertThatThrownBy(() -> service.create(VIEWER, request))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The selected pipeline template is archived and cannot be used for new jobs.");

        verify(repository, never()).saveAndFlush(any());
        verify(stageRepository, never()).saveAllAndFlush(any());
    }

    @Test
    void create_withoutATemplate_isABadRequest_andNothingIsStored() {
        JobVacancyRequest request = VacancyFixtures.complete().pipelineTemplateId(null)
                .toRequest(VacancyStatus.DRAFT, null);

        assertThatThrownBy(() -> service.create(VIEWER, request))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessage(JobVacancyRequest.PIPELINE_TEMPLATE_REQUIRED);

        verify(repository, never()).saveAndFlush(any());
        verify(stageRepository, never()).saveAllAndFlush(any());
    }

    // ---------------------------------------------------- update: pipeline

    @Test
    void update_withNewThresholds_savesThem_andNeverTouchesTheTemplateOrStages() {
        JobVacancy vacancy = stored(VacancyFixtures.draftOnPipeline(TENANT));
        JobVacancyRequest request = VacancyFixtures.complete().thresholds(85, 65).toRequest(null, 0);

        JobVacancyResponse response = service.update(VIEWER, vacancy.getId(), request);

        assertThat(response.autoThreshold()).isEqualTo(85);
        assertThat(response.manualThreshold()).isEqualTo(65);
        assertThat(response.pipelineTemplateId()).isEqualTo(VacancyFixtures.PIPELINE_TEMPLATE);
        assertThat(response.stageCount()).isEqualTo(4);
        verify(repository).saveAndFlush(vacancy);
        verify(templates, never()).get(any(), any(), anyBoolean());
        verify(stageRepository, never()).saveAllAndFlush(any());
    }

    @Test
    void update_withOnlyTheManualThreshold_keepsTheStoredAuto() {
        JobVacancy vacancy = stored(VacancyFixtures.draftOnPipeline(TENANT));
        JobVacancyRequest request = VacancyFixtures.complete().thresholds(null, 60).toRequest(null, 0);

        JobVacancyResponse response = service.update(VIEWER, vacancy.getId(), request);

        assertThat(response.autoThreshold()).isEqualTo(80);
        assertThat(response.manualThreshold()).isEqualTo(60);
    }

    @Test
    void update_withBlindModeOnly_keepsBothThresholds() {
        JobVacancy vacancy = stored(VacancyFixtures.draftOnPipeline(TENANT));
        JobVacancyRequest request = VacancyFixtures.complete().blindModeEnabled(true).toRequest(null, 0);

        JobVacancyResponse response = service.update(VIEWER, vacancy.getId(), request);

        assertThat(response.blindModeEnabled()).isTrue();
        assertThat(response.autoThreshold()).isEqualTo(80);
        assertThat(response.manualThreshold()).isEqualTo(70);
    }

    @Test
    void update_leavingTheSettingsOut_keepsThem() {
        JobVacancy vacancy = stored(VacancyFixtures.draftOnPipeline(TENANT));
        JobVacancyRequest request = VacancyFixtures.complete().thresholds(null, null).blindModeEnabled(null)
                .pipelineTemplateId(null).toRequest(null, 0);

        JobVacancyResponse response = service.update(VIEWER, vacancy.getId(), request);

        assertThat(response.autoThreshold()).isEqualTo(80);
        assertThat(response.manualThreshold()).isEqualTo(70);
        assertThat(response.blindModeEnabled()).isFalse();
        assertThat(response.pipelineTemplateId()).isEqualTo(VacancyFixtures.PIPELINE_TEMPLATE);
    }

    @ParameterizedTest
    @CsvSource(value = {
            "NULL, 85",   // manual override above the stored auto threshold of 80
            "NULL, 80",   // manual override equal to it
            "60, NULL",   // auto override below the stored manual threshold of 70
            "50, 50",     // both given, equal
    }, nullValues = "NULL")
    void update_withThresholdsThatEndUpOutOfOrder_isRefused_andNothingChanges(Integer auto, Integer manual) {
        JobVacancy vacancy = stored(VacancyFixtures.draftOnPipeline(TENANT));
        JobVacancyRequest request = VacancyFixtures.complete().thresholds(auto, manual).toRequest(null, 0);
        UUID vacancyId = vacancy.getId();

        assertThatThrownBy(() -> service.update(VIEWER, vacancyId, request))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(ScreeningThresholds.OUT_OF_ORDER);

        assertThat(vacancy.getAutoThreshold()).isEqualTo(80);
        assertThat(vacancy.getManualThreshold()).isEqualTo(70);
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void update_onAPublishedVacancy_mayChangeTheSettings() {
        JobVacancy vacancy = stored(VacancyFixtures.publishedOnPipeline(TENANT));
        JobVacancyRequest request = VacancyFixtures.complete().thresholds(90, 75).blindModeEnabled(true)
                .toRequest(null, 0);

        JobVacancyResponse response = service.update(VIEWER, vacancy.getId(), request);

        assertThat(response.status()).isEqualTo(VacancyStatus.PUBLISHED);
        assertThat(response.autoThreshold()).isEqualTo(90);
        assertThat(response.manualThreshold()).isEqualTo(75);
        assertThat(response.blindModeEnabled()).isTrue();
    }

    @Test
    void update_namingAnotherTemplate_isRefused_andNothingIsStored() {
        JobVacancy vacancy = stored(VacancyFixtures.draftOnPipeline(TENANT));
        JobVacancyRequest request = VacancyFixtures.complete().pipelineTemplateId(UUID.randomUUID())
                .thresholds(85, 65).title("Renamed").toRequest(null, 0);
        UUID vacancyId = vacancy.getId();

        assertThatThrownBy(() -> service.update(VIEWER, vacancyId, request))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(JobVacancy.TEMPLATE_CHANGE_REFUSED);

        assertThat(vacancy.getPipelineTemplateId()).isEqualTo(VacancyFixtures.PIPELINE_TEMPLATE);
        assertThat(vacancy.getAutoThreshold()).isEqualTo(80);
        assertThat(vacancy.content().title()).isEqualTo("Senior Backend Engineer");
        verify(repository, never()).saveAndFlush(any());
        verify(templates, never()).get(any(), any(), anyBoolean());
    }

    @Test
    void update_namingTheSameTemplate_isFine() {
        JobVacancy vacancy = stored(VacancyFixtures.draftOnPipeline(TENANT));
        JobVacancyRequest request = VacancyFixtures.complete().pipelineTemplateId(VacancyFixtures.PIPELINE_TEMPLATE)
                .toRequest(null, 0);

        assertThat(service.update(VIEWER, vacancy.getId(), request).pipelineTemplateId())
                .isEqualTo(VacancyFixtures.PIPELINE_TEMPLATE);
    }

    @Test
    void update_ofAVacancyWithoutAPipeline_refusesScreeningSettings() {
        JobVacancy vacancy = stored(VacancyFixtures.draft(TENANT));
        JobVacancyRequest request = VacancyFixtures.complete().pipelineTemplateId(null).blindModeEnabled(true)
                .toRequest(null, 0);
        UUID vacancyId = vacancy.getId();

        assertThatThrownBy(() -> service.update(VIEWER, vacancyId, request))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(JobVacancy.NO_PIPELINE);

        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void update_ofAVacancyWithoutAPipeline_stillEditsItsContent_whenNoSettingIsSent() {
        JobVacancy vacancy = stored(VacancyFixtures.draft(TENANT));
        JobVacancyRequest request = VacancyFixtures.complete().pipelineTemplateId(null).title("Edited")
                .toRequest(null, 0);

        JobVacancyResponse response = service.update(VIEWER, vacancy.getId(), request);

        assertThat(response.title()).isEqualTo("Edited");
        assertThat(response.autoThreshold()).isNull();
    }

    @Test
    void update_ofAClosedVacancy_namingAnotherTemplate_reportsClosed() {
        UUID vacancyId = stored(VacancyFixtures.closed(TENANT)).getId();
        JobVacancyRequest request = VacancyFixtures.complete().pipelineTemplateId(UUID.randomUUID())
                .toRequest(null, 0);

        assertThatThrownBy(() -> service.update(VIEWER, vacancyId, request))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This vacancy is closed and can no longer be edited.");
    }

    @Test
    void update_withAStaleVersion_namingAnotherTemplate_reportsTheConflict() {
        UUID vacancyId = stored(VacancyFixtures.draftOnPipeline(TENANT)).getId();
        JobVacancyRequest request = VacancyFixtures.complete().pipelineTemplateId(UUID.randomUUID())
                .toRequest(null, 7);

        assertThatThrownBy(() -> service.update(VIEWER, vacancyId, request))
                .isInstanceOf(ConcurrentUpdateException.class);
    }

    // -------------------------------------------------------------------- read

    @Test
    void get_returnsTheCallersOwnVacancy() {
        JobVacancy vacancy = stored(VacancyFixtures.draft(TENANT));

        assertThat(service.get(VIEWER, vacancy.getId()).id()).isEqualTo(vacancy.getId());
    }

    @Test
    void get_anotherTenantsVacancy_isNotFound_indistinguishableFromMissing() {
        UUID vacancyId = stored(VacancyFixtures.draft(TENANT)).getId();
        when(repository.findByIdAndTenantId(vacancyId, OTHER_TENANT)).thenReturn(Optional.empty());

        VacancyViewer outsider = new VacancyViewer(OTHER_TENANT, ACTOR, true);

        assertThatThrownBy(() -> service.get(outsider, vacancyId))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Vacancy not found");
    }

    @Test
    void get_aVacancyTheWorkerIsNotOn_isNotFound_soItsExistenceStaysHidden() {
        UUID vacancyId = UUID.randomUUID();
        when(repository.findWorkedOnBy(vacancyId, TENANT, ACTOR)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(WORKER, vacancyId))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Vacancy not found");
        verify(repository, never()).findByIdAndTenantId(any(), any());
    }

    @Test
    void get_aVacancyTheWorkerIsOn_isReturned() {
        JobVacancy vacancy = VacancyFixtures.draft(TENANT);
        when(repository.findWorkedOnBy(vacancy.getId(), TENANT, ACTOR)).thenReturn(Optional.of(vacancy));

        assertThat(service.get(WORKER, vacancy.getId()).id()).isEqualTo(vacancy.getId());
    }

    // -------------------------------------------------------------------- list

    @Test
    void list_withNoFilter_returnsEveryVacancy_archivedIncluded_newestFirst() {
        JobVacancy archived = VacancyFixtures.archived(TENANT);
        when(repository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(VacancyFixtures.draft(TENANT), archived)));

        Page<JobVacancyResponse> page = service.list(VIEWER, VacancyListFilter.none(), 0, 20);

        assertThat(page.getContent()).extracting(JobVacancyResponse::status)
                .containsExactly(VacancyStatus.DRAFT, VacancyStatus.ARCHIVED);
        verify(repository).findAll(any(Specification.class), pageable.capture());
        assertThat(pageable.getValue().getSort())
                .isEqualTo(Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
    }

    @Test
    void statusFilter_active_selectsEveryStateExceptArchived() {
        assertThat(JobVacancyService.statusesFor("ACTIVE")).hasValueSatisfying(selected ->
                assertThat(selected).containsExactlyInAnyOrder(
                        VacancyStatus.DRAFT, VacancyStatus.PUBLISHED, VacancyStatus.CLOSED));
    }

    @Test
    void statusFilter_singleStatus_isCaseInsensitive() {
        assertThat(JobVacancyService.statusesFor(" archived "))
                .hasValueSatisfying(selected -> assertThat(selected).containsExactly(VacancyStatus.ARCHIVED));
        assertThat(JobVacancyService.statusesFor(" ")).isEmpty();
    }

    @Test
    void list_unknownStatusFilter_isABadRequest() {
        VacancyListFilter filter = new VacancyListFilter("DELETED", null, null);

        assertThatThrownBy(() -> service.list(VIEWER, filter, 0, 20))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessage("status must be one of DRAFT, PUBLISHED, CLOSED, ARCHIVED or ACTIVE.");
    }

    @Test
    void list_assignedToSomethingThatIsNeitherMeNorAnId_isABadRequest() {
        VacancyListFilter filter = new VacancyListFilter(null, "bob", null);

        assertThatThrownBy(() -> service.list(VIEWER, filter, 0, 20))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("assignedTo");
    }

    @Test
    void list_acceptsEveryFilterAtOnce() {
        when(repository.findAll(any(Specification.class), any(Pageable.class))).thenReturn(Page.empty());
        VacancyListFilter filter = new VacancyListFilter("PUBLISHED", "Me", "Engineering");

        assertThat(service.list(WORKER, filter, 0, 20)).isEmpty();
        assertThat(service.list(VIEWER, new VacancyListFilter(null, UUID.randomUUID().toString(), null), 0, 20))
                .isEmpty();
    }

    @Test
    void list_capsThePageSizeAtOneHundred() {
        when(repository.findAll(any(Specification.class), any(Pageable.class))).thenReturn(Page.empty());

        service.list(VIEWER, VacancyListFilter.none(), 0, 5_000);

        verify(repository).findAll(any(Specification.class), pageable.capture());
        assertThat(pageable.getValue().getPageSize()).isEqualTo(100);
    }

    @Test
    void countByStatus_forAWorker_countsOnlyWhatTheyWorkOn() {
        when(repository.countWorkedOnByStatus(TENANT, ACTOR)).thenReturn(List.of(count(VacancyStatus.DRAFT, 2)));

        assertThat(service.countByStatus(WORKER)).containsEntry(VacancyStatus.DRAFT, 2L)
                .containsEntry(VacancyStatus.PUBLISHED, 0L);
        verify(repository, never()).countByStatus(any());
    }

    @Test
    void countByStatus_reportsEveryState_fillingInZeros_andKeepsArchived() {
        when(repository.countByStatus(TENANT)).thenReturn(List.of(
                count(VacancyStatus.PUBLISHED, 12), count(VacancyStatus.ARCHIVED, 4)));

        Map<VacancyStatus, Long> counts = service.countByStatus(VIEWER);

        assertThat(counts).containsExactly(
                Map.entry(VacancyStatus.DRAFT, 0L),
                Map.entry(VacancyStatus.PUBLISHED, 12L),
                Map.entry(VacancyStatus.CLOSED, 0L),
                Map.entry(VacancyStatus.ARCHIVED, 4L));
    }

    // ------------------------------------------------------------------ update

    @Test
    void update_withTheCurrentVersion_replacesTheContent() {
        JobVacancy vacancy = stored(VacancyFixtures.draftOnPipeline(TENANT));
        JobVacancyRequest request = VacancyFixtures.complete().title("Staff Engineer").toRequest(null, 0);

        JobVacancyResponse response = service.update(VIEWER, vacancy.getId(), request);

        assertThat(response.title()).isEqualTo("Staff Engineer");
        assertThat(response.status()).isEqualTo(VacancyStatus.DRAFT);
        verify(repository).saveAndFlush(vacancy);
    }

    @Test
    void update_neverChangesStatus_evenIfTheBodyCarriesOne() {
        JobVacancy vacancy = stored(VacancyFixtures.draftOnPipeline(TENANT));
        JobVacancyRequest request = VacancyFixtures.complete().toRequest(VacancyStatus.PUBLISHED, 0);

        JobVacancyResponse response = service.update(VIEWER, vacancy.getId(), request);

        assertThat(response.status()).isEqualTo(VacancyStatus.DRAFT);
        assertThat(response.publishedAt()).isNull();
    }

    @Test
    void update_withAStaleVersion_isAConflictAndNothingIsStored() {
        JobVacancy vacancy = stored(VacancyFixtures.draftOnPipeline(TENANT));
        JobVacancyRequest request = VacancyFixtures.complete().title("Lost the race").toRequest(null, 7);
        UUID vacancyId = vacancy.getId();

        assertThatThrownBy(() -> service.update(VIEWER, vacancyId, request))
                .isInstanceOf(ConcurrentUpdateException.class)
                .hasMessageStartingWith("Someone else saved changes to this vacancy");

        assertThat(vacancy.content().title()).isEqualTo("Senior Backend Engineer");
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void update_onAPublishedVacancy_keepsItLive() {
        JobVacancy vacancy = stored(VacancyFixtures.publishedOnPipeline(TENANT));
        JobVacancyRequest request = VacancyFixtures.complete().jobSummary("A sharper summary.").toRequest(null, 0);

        JobVacancyResponse response = service.update(VIEWER, vacancy.getId(), request);

        assertThat(response.status()).isEqualTo(VacancyStatus.PUBLISHED);
        assertThat(response.jobSummary()).isEqualTo("A sharper summary.");
    }

    @Test
    void update_onAPublishedVacancy_thatWouldLeaveItIncomplete_isRefused() {
        UUID vacancyId = stored(VacancyFixtures.publishedOnPipeline(TENANT)).getId();
        JobVacancyRequest request = VacancyFixtures.complete().requiredSkills(List.of()).toRequest(null, 0);

        assertThatThrownBy(() -> service.update(VIEWER, vacancyId, request))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("A published vacancy has to stay complete: add at least one required skill.");

        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void update_onAClosedVacancy_isRefused() {
        UUID vacancyId = stored(VacancyFixtures.closed(TENANT)).getId();
        JobVacancyRequest request = VacancyFixtures.complete().toRequest(null, 0);

        assertThatThrownBy(() -> service.update(VIEWER, vacancyId, request))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This vacancy is closed and can no longer be edited.");

        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void update_onAClosedVacancy_reportsClosed_evenWhenTheVersionIsAlsoStale() {
        // Both are true once someone else has closed it; "closed" is the one
        // the recruiter can act on.
        UUID vacancyId = stored(VacancyFixtures.closed(TENANT)).getId();
        JobVacancyRequest request = VacancyFixtures.complete().toRequest(null, 99);

        assertThatThrownBy(() -> service.update(VIEWER, vacancyId, request))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void update_anotherTenantsVacancy_isNotFound() {
        UUID vacancyId = UUID.randomUUID();
        when(repository.findByIdAndTenantId(vacancyId, TENANT)).thenReturn(Optional.empty());
        JobVacancyRequest request = VacancyFixtures.complete().toRequest(null, 0);

        assertThatThrownBy(() -> service.update(VIEWER, vacancyId, request))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // --------------------------------------------------------------- lifecycle

    @Test
    void publish_movesADraftLive() {
        JobVacancy vacancy = stored(VacancyFixtures.draft(TENANT));

        JobVacancyResponse response = service.publish(VIEWER, vacancy.getId());

        assertThat(response.status()).isEqualTo(VacancyStatus.PUBLISHED);
        assertThat(response.publishedAt()).isEqualTo(NOW);
        verify(repository).saveAndFlush(vacancy);
    }

    @Test
    void publish_judgesTheDeadlineAgainstTheTenantsOwnDate() {
        // The deadline is "today" in the tenant's timezone even though it may
        // already be yesterday somewhere else — it must still be publishable.
        JobVacancy vacancy = stored(VacancyFixtures.persisted(
                new JobVacancy(TENANT, VacancyFixtures.complete().applicationDeadline(TODAY).build())));

        assertThat(service.publish(VIEWER, vacancy.getId()).status()).isEqualTo(VacancyStatus.PUBLISHED);
        verify(calendar).today(TENANT);
    }

    @Test
    void publish_anIncompleteDraft_isRefusedAndNothingIsStored() {
        UUID vacancyId = stored(VacancyFixtures.persisted(
                new JobVacancy(TENANT, VacancyFixtures.blank().build()))).getId();

        assertThatThrownBy(() -> service.publish(VIEWER, vacancyId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageStartingWith("This vacancy can't be published yet: add a job title,");

        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void close_stopsAPublishedVacancy() {
        JobVacancy vacancy = stored(VacancyFixtures.published(TENANT));

        JobVacancyResponse response = service.close(VIEWER, vacancy.getId());

        assertThat(response.status()).isEqualTo(VacancyStatus.CLOSED);
        assertThat(response.closedAt()).isEqualTo(NOW);
    }

    @Test
    void close_aDraft_isRefusedAndNothingIsStored() {
        UUID vacancyId = stored(VacancyFixtures.draft(TENANT)).getId();

        assertThatThrownBy(() -> service.close(VIEWER, vacancyId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Only a published vacancy can be closed. This vacancy is a draft.");

        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void archive_retiresAClosedVacancy_withoutDeletingAnything() {
        JobVacancy vacancy = stored(VacancyFixtures.closed(TENANT));

        JobVacancyResponse response = service.archive(VIEWER, vacancy.getId());

        assertThat(response.status()).isEqualTo(VacancyStatus.ARCHIVED);
        assertThat(response.archivedAt()).isEqualTo(NOW);
        // Retained: the advert and its whole history are still on the response.
        assertThat(response.title()).isEqualTo("Senior Backend Engineer");
        assertThat(response.publishedAt()).isNotNull();
        assertThat(response.closedAt()).isNotNull();
        verify(repository, never()).delete(any(JobVacancy.class));
        verify(repository, never()).deleteById(any());
    }

    @Test
    void archive_aPublishedVacancy_isRefused() {
        UUID vacancyId = stored(VacancyFixtures.published(TENANT)).getId();

        assertThatThrownBy(() -> service.archive(VIEWER, vacancyId))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Only a closed vacancy can be archived. This vacancy is published.");
    }

    @Test
    void everyLifecycleMove_onAnotherTenantsVacancy_isNotFound() {
        UUID vacancyId = UUID.randomUUID();
        when(repository.findByIdAndTenantId(vacancyId, TENANT)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.publish(VIEWER, vacancyId))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.close(VIEWER, vacancyId))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.archive(VIEWER, vacancyId))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.duplicate(VIEWER, vacancyId))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(repository, never()).saveAndFlush(any());
    }

    // --------------------------------------------------------------- duplicate

    @Test
    void duplicate_putsTheCopyOnTheSourcesPipeline_withTheSourcesOwnStages() {
        JobVacancy source = stored(VacancyFixtures.publishedOnPipeline(TENANT));
        source.updatePipelineSettings(85, 65, true);
        when(stageRepository.findAllByJobIdOrderByPositionAsc(source.getId())).thenReturn(List.of(
                new JobStage(TENANT, source.getId(), 0, StageType.POST_APPLICATION, "Applied", null),
                new JobStage(TENANT, source.getId(), 1, StageType.INTERVIEW, "Panel", 70),
                new JobStage(TENANT, source.getId(), 2, StageType.ONBOARD, "Onboard", null)));
        ArgumentCaptor<List<JobStage>> copied = ArgumentCaptor.captor();

        JobVacancyResponse copy = service.duplicate(VIEWER, source.getId());

        assertThat(copy.pipelineTemplateId()).isEqualTo(VacancyFixtures.PIPELINE_TEMPLATE);
        assertThat(copy.pipelineTemplateName()).isEqualTo(VacancyFixtures.PIPELINE_TEMPLATE_NAME);
        assertThat(copy.autoThreshold()).isEqualTo(85);
        assertThat(copy.manualThreshold()).isEqualTo(65);
        assertThat(copy.blindModeEnabled()).isTrue();
        assertThat(copy.stageCount()).isEqualTo(4);
        verify(stageRepository).saveAllAndFlush(copied.capture());
        assertThat(copied.getValue())
                .extracting(JobStage::getTenantId, JobStage::getJobId, JobStage::getPosition,
                        JobStage::getStageType, JobStage::getName, JobStage::getBenchmark)
                .containsExactly(
                        tuple(TENANT, copy.id(), 0, StageType.POST_APPLICATION, "Applied", null),
                        tuple(TENANT, copy.id(), 1, StageType.INTERVIEW, "Panel", 70),
                        tuple(TENANT, copy.id(), 2, StageType.ONBOARD, "Onboard", null));
        // The copy is the source's snapshot: the template is never read again.
        verify(templates, never()).get(any(), any(), anyBoolean());
    }

    @Test
    void duplicate_ofAVacancyOlderThanTemplates_hasNoPipeline_andCopiesNoStages() {
        JobVacancy source = stored(VacancyFixtures.published(TENANT));

        JobVacancyResponse copy = service.duplicate(VIEWER, source.getId());

        assertThat(copy.pipelineTemplateId()).isNull();
        assertThat(copy.autoThreshold()).isNull();
        verify(stageRepository, never()).saveAllAndFlush(any());
    }

    @Test
    void duplicate_createsANewDraftPrefilledFromTheSource() {
        JobVacancy source = stored(VacancyFixtures.published(TENANT));

        JobVacancyResponse copy = service.duplicate(VIEWER, source.getId());

        assertThat(copy.id()).isNotEqualTo(source.getId());
        assertThat(copy.status()).isEqualTo(VacancyStatus.DRAFT);
        assertThat(copy.version()).isZero();
        assertThat(copy.title()).isEqualTo("Senior Backend Engineer (copy)");
        assertThat(copy.applicationDeadline()).isNull();
        assertThat(copy.publishedAt()).isNull();
        assertThat(copy.requiredSkills()).isEqualTo(source.content().requiredSkills());
        assertThat(copy.jobDescription()).isEqualTo(source.content().jobDescription());
    }

    @Test
    void duplicate_leavesTheSourceExactlyAsItWas() {
        JobVacancy source = stored(VacancyFixtures.published(TENANT));

        service.duplicate(VIEWER, source.getId());

        assertThat(source.getStatus()).isEqualTo(VacancyStatus.PUBLISHED);
        assertThat(source.content()).isEqualTo(VacancyFixtures.complete().build());
        verify(repository).saveAndFlush(savedVacancy.capture());
        assertThat(savedVacancy.getValue()).isNotSameAs(source);
    }

    @ParameterizedTest
    @EnumSource(VacancyStatus.class)
    void duplicate_worksFromAnyState_theSourceIsOnlyRead(VacancyStatus sourceStatus) {
        JobVacancy source = stored(switch (sourceStatus) {
            case DRAFT -> VacancyFixtures.draft(TENANT);
            case PUBLISHED -> VacancyFixtures.published(TENANT);
            case CLOSED -> VacancyFixtures.closed(TENANT);
            case ARCHIVED -> VacancyFixtures.archived(TENANT);
        });

        JobVacancyResponse copy = service.duplicate(VIEWER, source.getId());

        assertThat(copy.status()).isEqualTo(VacancyStatus.DRAFT);
        assertThat(source.getStatus()).isEqualTo(sourceStatus);
    }

    @Test
    void duplicate_dropsAnAssigneeWhoIsNoLongerAnActiveMember() {
        UUID departed = UUID.randomUUID();
        UUID stillHere = UUID.randomUUID();
        when(userDirectory.isActiveMember(TENANT, departed)).thenReturn(false);
        when(userDirectory.isActiveMember(TENANT, stillHere)).thenReturn(true);
        JobVacancy source = stored(VacancyFixtures.persisted(new JobVacancy(TENANT,
                VacancyFixtures.complete().assignedRecruiterId(departed).hiringManagerId(stillHere).build())));

        JobVacancyResponse copy = service.duplicate(VIEWER, source.getId());

        assertThat(copy.assignedRecruiterId()).isNull();
        assertThat(copy.hiringManagerId()).isEqualTo(stillHere);
    }

    @Test
    void create_recordsTheCallerAsTheCreator() {
        JobVacancyRequest request = VacancyFixtures.complete().toRequest(VacancyStatus.DRAFT, null);

        JobVacancyResponse response = service.create(VIEWER, request);

        assertThat(response.createdBy()).isEqualTo(ACTOR);
    }

    @Test
    void get_namesTheCreator_soNoScreenNeedsTheTeamRoster() {
        UUID creator = UUID.randomUUID();
        JobVacancy vacancy = stored(createdBy(VacancyFixtures.draft(TENANT), creator));
        when(userDirectory.describe(TENANT, List.of(creator))).thenReturn(Map.of(
                creator, new MemberSummary(creator, "Dilini", "Wickramasinghe", "d@lumora.test", "Owner", "ACTIVE")));

        assertThat(service.get(VIEWER, vacancy.getId()).createdByName()).isEqualTo("Dilini Wickramasinghe");
    }

    @Test
    void get_aCreatorWhoNoLongerExists_isNamedAsNobody() {
        JobVacancy vacancy = stored(createdBy(VacancyFixtures.draft(TENANT), UUID.randomUUID()));

        JobVacancyResponse response = service.get(VIEWER, vacancy.getId());

        assertThat(response.createdBy()).isNotNull();
        assertThat(response.createdByName()).isNull();
    }

    @Test
    void list_namesEveryCreatorOnThePage_inOneLookup() {
        UUID creator = UUID.randomUUID();
        JobVacancy first = createdBy(VacancyFixtures.draft(TENANT), creator);
        JobVacancy second = createdBy(VacancyFixtures.draft(TENANT), creator);
        when(repository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(first, second)));
        when(userDirectory.describe(TENANT, Set.of(creator))).thenReturn(Map.of(
                creator, new MemberSummary(creator, "Ada", "Lovelace", "ada@acme.io", "Recruiter", "ACTIVE")));

        assertThat(service.list(VIEWER, VacancyListFilter.none(), 0, 20).getContent())
                .extracting(JobVacancyResponse::createdByName)
                .containsExactly("Ada Lovelace", "Ada Lovelace");
        verify(userDirectory).describe(TENANT, Set.of(creator));
    }

    // --------------------------------------------------------- interview panels

    @Test
    void create_storesTheInterviewPanelsItCarries() {
        JobVacancyRequest request = staffed(VacancyFixtures.complete().toRequest(VacancyStatus.DRAFT, null));

        service.create(VIEWER, request);

        verify(panelRepository).save(any(JobStagePanel.class));
        verify(interviewerRepository).save(any(JobStageInterviewer.class));
    }

    @Test
    void create_asPublished_withAnInterviewRoundUnstaffed_isRefusedAndNothingIsStored() {
        JobVacancyRequest request = VacancyFixtures.complete().toRequest(VacancyStatus.PUBLISHED, null);

        assertThatThrownBy(() -> service.create(VIEWER, request))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This vacancy can't be published yet: Technical Round needs its interviewers.");

        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void create_asDraft_mayLeaveAnInterviewRoundShort() {
        JobVacancyRequest request = withPanels(VacancyFixtures.complete().toRequest(VacancyStatus.DRAFT, null),
                List.of(new InterviewPanelRequest(2, 3, List.of(INTERVIEWER))));

        assertThat(service.create(VIEWER, request).status()).isEqualTo(VacancyStatus.DRAFT);
    }

    @Test
    void publish_withAnInterviewRoundShort_isRefusedAndNothingIsStored() {
        JobVacancy vacancy = stored(VacancyFixtures.draftOnPipeline(TENANT));
        JobStage round = new JobStage(TENANT, vacancy.getId(), 2, StageType.INTERVIEW, "Technical Round", 75);
        ReflectionTestUtils.setField(round, "id", UUID.randomUUID());
        copiedStages.put(vacancy.getId(), List.of(round));
        when(panelRepository.findAllByJobId(vacancy.getId()))
                .thenReturn(List.of(new JobStagePanel(TENANT, vacancy.getId(), round.getId(), 2, ACTOR)));

        assertThatThrownBy(() -> service.publish(VIEWER, vacancy.getId()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This vacancy can't be published yet: Technical Round needs 2 interviewers, 0 chosen.");

        verify(repository, never()).saveAndFlush(any());
    }

    // -------------------------------------------------------- feature switches

    @Test
    void create_startsWithTheCompanysDefaults_whenTheRequestLeavesTheSwitchesOut() {
        when(tenantService.getSettings(TENANT)).thenReturn(companySwitches(true, false));
        JobVacancyRequest request = VacancyFixtures.complete().toRequest(VacancyStatus.DRAFT, null);

        JobVacancyResponse response = service.create(VIEWER, request);

        assertThat(response.aiScreeningEnabled()).isTrue();
        assertThat(response.candidateMatchingEnabled()).isFalse();
    }

    @Test
    void create_withBothSwitchesGiven_doesNotLookAtTheDefaults() {
        JobVacancyRequest request = withSwitches(VacancyFixtures.complete().toRequest(VacancyStatus.DRAFT, null),
                false, true);

        JobVacancyResponse response = service.create(VIEWER, request);

        assertThat(response.candidateMatchingEnabled()).isTrue();
        verify(tenantService, never()).getSettings(any());
    }

    @Test
    void update_keepsTheSwitches_whenTheRequestLeavesThemOut() {
        JobVacancy vacancy = stored(VacancyFixtures.draftOnPipeline(TENANT));
        vacancy.switchFeatures(true, true);
        JobVacancyRequest request = VacancyFixtures.complete().toRequest(VacancyStatus.DRAFT, vacancy.getVersion());

        JobVacancyResponse response = service.update(VIEWER, vacancy.getId(), request);

        assertThat(response.aiScreeningEnabled()).isTrue();
        assertThat(response.candidateMatchingEnabled()).isTrue();
    }

    @Test
    void switchFeatures_changesOnlyTheSwitchesGiven() {
        JobVacancy vacancy = stored(VacancyFixtures.published(TENANT));
        vacancy.switchFeatures(false, true);

        JobVacancyResponse response = service.switchFeatures(VIEWER, vacancy.getId(),
                new VacancyFeaturesRequest(true, null));

        assertThat(response.aiScreeningEnabled()).isTrue();
        assertThat(response.candidateMatchingEnabled()).isTrue();
        verify(repository).saveAndFlush(vacancy);
    }

    @Test
    void switchFeatures_onAClosedVacancy_isRefused() {
        UUID vacancyId = stored(VacancyFixtures.closed(TENANT)).getId();
        VacancyFeaturesRequest request = new VacancyFeaturesRequest(true, true);

        assertThatThrownBy(() -> service.switchFeatures(VIEWER, vacancyId, request))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void duplicate_copiesTheSourcesSwitches() {
        JobVacancy source = stored(VacancyFixtures.draft(TENANT));
        source.switchFeatures(true, false);

        JobVacancyResponse copy = service.duplicate(VIEWER, source.getId());

        assertThat(copy.aiScreeningEnabled()).isTrue();
        assertThat(copy.candidateMatchingEnabled()).isFalse();
    }

    @Test
    void create_filesTheVacancyUnderTheIndustryThePolicyResolves() {
        JobVacancyRequest request = VacancyFixtures.complete().toRequest(VacancyStatus.DRAFT, null);
        when(industryPolicy.resolve(TENANT, null, null)).thenReturn("Information Technology");

        assertThat(service.create(VIEWER, request).industry()).isEqualTo("Information Technology");
    }

    @Test
    void update_letsThePolicyKeepTheCurrentIndustry() {
        JobVacancy vacancy = stored(VacancyFixtures.draftOnPipeline(TENANT));
        vacancy.fileUnder("Healthcare");
        JobVacancyRequest request = VacancyFixtures.complete().toRequest(VacancyStatus.DRAFT, vacancy.getVersion());
        when(industryPolicy.resolve(TENANT, null, "Healthcare")).thenReturn("Healthcare");

        assertThat(service.update(VIEWER, vacancy.getId(), request).industry()).isEqualTo("Healthcare");
    }

    @Test
    void duplicate_asksThePolicyWhetherTheSourcesIndustryStillApplies() {
        JobVacancy source = stored(VacancyFixtures.draft(TENANT));
        source.fileUnder("Manufacturing");
        when(industryPolicy.forDuplicate(TENANT, "Manufacturing")).thenReturn("Education");

        assertThat(service.duplicate(VIEWER, source.getId()).industry()).isEqualTo("Education");
    }

    @Test
    void duplicate_bringsTheHiringTeamAlong_andIsCreatedByWhoeverDuplicatedIt() {
        JobVacancy source = stored(VacancyFixtures.published(TENANT));

        JobVacancyResponse copy = service.duplicate(VIEWER, source.getId());

        assertThat(copy.createdBy()).isEqualTo(ACTOR);
        verify(hiringTeam).copyTeam(TENANT, source.getId(), copy.id(), ACTOR);
    }

    // ----------------------------------------------------------------- helpers

    private static TenantSettingsResponse companySwitches(boolean aiScreening, boolean candidateMatching) {
        return new TenantSettingsResponse(false, aiScreening, candidateMatching, null);
    }

    // ------------------------------------------------- ideal candidate matching

    @Test
    void create_recordsThatTheTemplateOffersIdealMatching() {
        JobVacancyResponse response = service.create(VIEWER,
                VacancyFixtures.complete().toRequest(VacancyStatus.DRAFT, null));

        assertThat(response.idealMatchingAvailable()).isTrue();
        assertThat(response.idealMatchingEnabled()).isFalse();
        assertThat(response.toolsAndTechnologies()).containsExactly("Docker", "Git");
    }

    @Test
    void create_storesTheIdealCandidateItCarries() {
        JobVacancyRequest request = VacancyFixtures.complete()
                .idealMatching(matching(new MatchingCriterionRequest(MatchingCategory.TECHNICAL_SKILL, "Java", 40,
                        MatchingRequirement.MUST_HAVE)))
                .toRequest(VacancyStatus.DRAFT, null);

        JobVacancyResponse response = service.create(VIEWER, request);

        assertThat(response.idealMatchingEnabled()).isTrue();
        verify(criteriaRepository).saveAllAndFlush(any());
    }

    @Test
    void create_asPublished_withIdealCandidateWeightsShortOfAHundred_isRefusedAndNothingIsStored() {
        JobVacancyRequest request = staffed(VacancyFixtures.complete()
                .idealMatching(matching(new MatchingCriterionRequest(MatchingCategory.TECHNICAL_SKILL, "Java", 40,
                        MatchingRequirement.MUST_HAVE)))
                .toRequest(VacancyStatus.PUBLISHED, null));

        assertThatThrownBy(() -> service.create(VIEWER, request))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This vacancy can't be published yet: the ideal candidate weights add up to 40%; "
                        + "they need to total 100%.");
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void publish_withIdealMatchingOnAndWeightsShort_isRefused() {
        JobVacancy vacancy = stored(VacancyFixtures.draftOnPipeline(TENANT));
        vacancy.offerIdealMatching(true);
        vacancy.describeIdealCandidate(true, List.of(), List.of());
        when(criteriaRepository.findAllByJobIdOrderByPositionAscNameAsc(vacancy.getId())).thenReturn(List.of(
                new JobScreeningCriteria(TENANT, vacancy.getId(), "Java", new java.math.BigDecimal("0.700"))));

        assertThatThrownBy(() -> service.publish(VIEWER, vacancy.getId()))
                .hasMessageContaining("add up to 70%");
        verify(repository, never()).saveAndFlush(any());
    }

    private static IdealMatchingRequest matching(MatchingCriterionRequest... criteria) {
        return new IdealMatchingRequest(true, List.of(criteria), List.of(), List.of());
    }

    /** The vacancy as filed by {@code creator}. */
    private static JobVacancy createdBy(JobVacancy vacancy, UUID creator) {
        ReflectionTestUtils.setField(vacancy, "createdBy", creator);
        return vacancy;
    }

    /** The request with the sample template's interview round fully staffed. */
    private static JobVacancyRequest staffed(JobVacancyRequest r) {
        return withPanels(r, List.of(new InterviewPanelRequest(2, 1, List.of(INTERVIEWER))));
    }

    /** The request carrying the given interview panels; everything else as given. */
    private static JobVacancyRequest withPanels(JobVacancyRequest r, List<InterviewPanelRequest> panels) {
        return new JobVacancyRequest(
                r.title(), r.department(), r.industry(), r.openings(), r.employmentType(), r.workplaceType(),
                r.location(), r.applicationDeadline(), r.jobSummary(), r.jobDescription(), r.keyResponsibilities(),
                r.requiredSkills(), r.preferredSkills(), r.minimumExperienceYears(), r.education(),
                r.certifications(), r.languageRequirements(), r.otherRequirements(),
                r.salaryMin(), r.salaryMax(), r.currency(), r.payPeriod(), r.benefits(),
                r.workingDays(), r.workingHours(), r.shiftType(), r.expectedHoursPerWeek(),
                r.assignedRecruiterId(), r.hiringManagerId(), r.recruitmentPipelineId(), r.screeningQuestions(),
                r.aiScreeningEnabled(), r.candidateMatchingEnabled(),
                r.pipelineTemplateId(), r.autoThreshold(), r.manualThreshold(), r.blindModeEnabled(),
                r.status(), r.version(), panels, r.toolsAndTechnologies(), r.idealMatching());
    }

    /** The request with its two feature switches set; everything else as given. */
    private static JobVacancyRequest withSwitches(JobVacancyRequest r, boolean aiScreening, boolean matching) {
        return new JobVacancyRequest(
                r.title(), r.department(), r.industry(), r.openings(), r.employmentType(), r.workplaceType(),
                r.location(), r.applicationDeadline(), r.jobSummary(), r.jobDescription(), r.keyResponsibilities(),
                r.requiredSkills(), r.preferredSkills(), r.minimumExperienceYears(), r.education(),
                r.certifications(), r.languageRequirements(), r.otherRequirements(),
                r.salaryMin(), r.salaryMax(), r.currency(), r.payPeriod(), r.benefits(),
                r.workingDays(), r.workingHours(), r.shiftType(), r.expectedHoursPerWeek(),
                r.assignedRecruiterId(), r.hiringManagerId(), r.recruitmentPipelineId(), r.screeningQuestions(),
                aiScreening, matching,
                r.pipelineTemplateId(), r.autoThreshold(), r.manualThreshold(), r.blindModeEnabled(),
                r.status(), r.version(), r.interviewPanels(), r.toolsAndTechnologies(), r.idealMatching());
    }

    private static VacancyStatusCount count(VacancyStatus status, long total) {
        return new VacancyStatusCount() {
            @Override
            public VacancyStatus getStatus() {
                return status;
            }

            @Override
            public long getTotal() {
                return total;
            }
        };
    }
}
