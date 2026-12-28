package com.talentpipe.common.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

class TransactionOutcomeTest {

    private final List<String> ran = new ArrayList<>();

    @AfterEach
    void endTransaction() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void withoutATransaction_onlyTheCommitWorkRuns() {
        register();

        assertThat(ran).containsExactly("commit");
    }

    @Test
    void aCommit_runsOnlyTheCommitWork_andNotBefore() {
        TransactionSynchronizationManager.initSynchronization();
        register();
        assertThat(ran).isEmpty();

        TransactionSynchronizationUtils.triggerAfterCommit();
        TransactionSynchronizationUtils.triggerAfterCompletion(TransactionSynchronization.STATUS_COMMITTED);

        assertThat(ran).containsExactly("commit");
    }

    @Test
    void aRollback_runsOnlyTheRollbackWork() {
        TransactionSynchronizationManager.initSynchronization();
        register();

        TransactionSynchronizationUtils.triggerAfterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);

        assertThat(ran).containsExactly("rollback");
    }

    private void register() {
        TransactionOutcome.afterCommit(() -> ran.add("commit"));
        TransactionOutcome.afterRollback(() -> ran.add("rollback"));
    }
}
