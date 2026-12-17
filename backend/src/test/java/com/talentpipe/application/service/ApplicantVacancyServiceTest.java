package com.talentpipe.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.talentpipe.application.dto.ApplicantCounts;
import com.talentpipe.application.dto.ApplicantVacancy;
import com.talentpipe.common.exception.InvalidRequestException;
import com.talentpipe.job.service.VacancyViewer;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/** The applicants area's vacancy overview: its scope and how a row is read. */
class ApplicantVacancyServiceTest {

    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final ApplicantVacancyService service = new ApplicantVacancyService(jdbc);

    private MapSqlParameterSource listedWith(VacancyViewer viewer, String status) {
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class))).thenReturn(List.of());
        service.list(viewer, status);
        ArgumentCaptor<MapSqlParameterSource> params = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).query(anyString(), params.capture(), any(RowMapper.class));
        return params.getValue();
    }

    @Test
    void aViewerWithViewAll_seesTheWholeCompany_publishedByDefault() {
        VacancyViewer viewer = new VacancyViewer(UUID.randomUUID(), UUID.randomUUID(), true);

        MapSqlParameterSource params = listedWith(viewer, null);

        assertThat(params.getValue("seesAll")).isEqualTo(true);
        assertThat(params.getValue("status")).isEqualTo("PUBLISHED");
        assertThat(params.getValue("tenantId")).isEqualTo(viewer.tenantId());
        assertThat(params.getValue("userId")).isEqualTo(viewer.userId());
    }

    @Test
    void anyoneElse_seesOnlyWhatTheyWorkOn() {
        VacancyViewer viewer = new VacancyViewer(UUID.randomUUID(), UUID.randomUUID(), false);

        MapSqlParameterSource params = listedWith(viewer, "Closed");

        assertThat(params.getValue("seesAll")).isEqualTo(false);
        assertThat(params.getValue("status")).isEqualTo("CLOSED");
    }

    @Test
    void anUnknownStatus_isRefused() {
        VacancyViewer viewer = new VacancyViewer(UUID.randomUUID(), UUID.randomUUID(), true);

        assertThatThrownBy(() -> service.list(viewer, "archived")).isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void aRow_carriesTheVacancy_itsCounts_andItsDates() throws SQLException {
        UUID id = UUID.randomUUID();
        OffsetDateTime published = OffsetDateTime.of(2026, 11, 1, 9, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime applied = published.plusDays(3);
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("id", UUID.class)).thenReturn(id);
        when(rs.getString("title")).thenReturn("Backend Engineer");
        when(rs.getString("status")).thenReturn("PUBLISHED");
        when(rs.getObject("published_at", OffsetDateTime.class)).thenReturn(published);
        when(rs.getObject("last_applied_at", OffsetDateTime.class)).thenReturn(applied);
        when(rs.getObject("application_deadline", LocalDate.class)).thenReturn(LocalDate.of(2026, 12, 31));
        when(rs.getBoolean("blind_mode_enabled")).thenReturn(true);
        when(rs.getLong("all_count")).thenReturn(7L);
        when(rs.getLong("manual")).thenReturn(2L);

        ApplicantVacancy row = ApplicantVacancyService.row(rs);

        assertThat(row.id()).isEqualTo(id);
        assertThat(row.title()).isEqualTo("Backend Engineer");
        assertThat(row.publishedAt()).isEqualTo(published.toInstant());
        assertThat(row.lastAppliedAt()).isEqualTo(applied.toInstant());
        assertThat(row.applicationDeadline()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(row.blindMode()).isTrue();
        assertThat(row.counts()).isEqualTo(new ApplicantCounts(7, 0, 0, 2, 0, 0, 0));
    }

    @Test
    void aVacancyNobodyAppliedTo_hasNoLastApplication() throws SQLException {
        ResultSet rs = mock(ResultSet.class);

        ApplicantVacancy row = ApplicantVacancyService.row(rs);

        assertThat(row.publishedAt()).isNull();
        assertThat(row.lastAppliedAt()).isNull();
        assertThat(row.applicationDeadline()).isNull();
    }
}
