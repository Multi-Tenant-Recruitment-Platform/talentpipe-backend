package com.talentpipe.application.screening;

import com.talentpipe.application.service.ApplicationScreeningService;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Picks up screenings that never finished. They are queued in memory, so a
 * restart, a crash or a full queue loses them and the applicant would wait
 * unscreened for good.
 *
 * <p>Safe on several instances: each claims one row at a time by touching
 * {@code updated_at} under {@code SKIP LOCKED}, so a claimed row is not stale
 * again until {@link #STALE} has passed. Should the claimer die too, the row
 * simply becomes claimable once more.</p>
 *
 * <p>Only applications younger than {@link #RECENT} are taken. Older ones may
 * predate screening altogether, and screening them can reject people months
 * later; {@link PendingScreeningBackfill} is the deliberate way to do that.</p>
 */
@Component
public class LostScreeningRecovery {

    static final String STALE = "15 minutes";
    static final String RECENT = "3 days";
    /** Keeps one run finite when the AI service answers quickly but wrongly. */
    static final int MAX_PER_RUN = 200;

    private static final Logger log = LoggerFactory.getLogger(LostScreeningRecovery.class);

    private static final String CLAIM_APPLICATIONS = """
            UPDATE applications SET updated_at = now()
            WHERE id IN (
                SELECT id FROM applications
                WHERE review_status = 'PENDING_SCREENING'
                  AND updated_at < now() - CAST(? AS interval)
                  AND created_at > now() - CAST(? AS interval)
                ORDER BY created_at, id
                LIMIT 1
                FOR UPDATE SKIP LOCKED)
            RETURNING id
            """;

    private static final String CLAIM_RESCORES = """
            UPDATE application_scores SET updated_at = now()
            WHERE id IN (
                SELECT id FROM application_scores
                WHERE status = 'PENDING'
                  AND updated_at < now() - CAST(? AS interval)
                ORDER BY updated_at, id
                LIMIT 1
                FOR UPDATE SKIP LOCKED)
            RETURNING application_id
            """;

    private final JdbcTemplate jdbc;
    private final ApplicationScreeningService screening;
    private final ApplicationScreeningOrchestrator rescoring;

    public LostScreeningRecovery(JdbcTemplate jdbc, ApplicationScreeningService screening,
                                 ApplicationScreeningOrchestrator rescoring) {
        this.jdbc = jdbc;
        this.screening = screening;
        this.rescoring = rescoring;
    }

    @Scheduled(initialDelayString = "${talentpipe.ai.screening-recovery-interval:PT5M}",
            fixedDelayString = "${talentpipe.ai.screening-recovery-interval:PT5M}")
    public void recover() {
        int applications = drain(() -> jdbc.queryForList(CLAIM_APPLICATIONS, UUID.class, STALE, RECENT),
                id -> screening.screen(id) != ApplicationScreeningService.Result.NO_SCREENER);
        int rescores = drain(() -> jdbc.queryForList(CLAIM_RESCORES, UUID.class, STALE), id -> {
            rescoring.screen(id, true);
            return true;
        });
        if (applications > 0 || rescores > 0) {
            log.info("Screening recovery: {} unscreened application(s) and {} rescore(s) picked up",
                    applications, rescores);
        }
    }

    /**
     * Claims and screens until nothing is left.
     *
     * @param screen answers whether to go on
     * @return how many were claimed
     */
    private static int drain(Supplier<List<UUID>> claim, Predicate<UUID> screen) {
        for (int done = 0; done < MAX_PER_RUN; done++) {
            List<UUID> claimed = claim.get();
            if (claimed.isEmpty()) {
                return done;
            }
            UUID id = claimed.get(0);
            try {
                if (!screen.test(id)) {
                    return done;
                }
            } catch (RuntimeException ex) {
                log.warn("Screening recovery: application {} not screened ({})", id, ex.getClass().getSimpleName());
            }
        }
        return MAX_PER_RUN;
    }
}
