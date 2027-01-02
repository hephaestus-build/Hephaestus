package de.tum.cit.aet.hephaestus.context.integrations.git.entities;

import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.springframework.transaction.annotation.Transactional;

public interface CommitAdmission {
    @Transactional
    void upsertPushedCommit(CommitObservation commit, int changedFiles, Instant now);

    @Transactional
    void upsertCommit(
            CommitObservation commit,
            @Nullable Integer additions,
            @Nullable Integer deletions,
            @Nullable Integer changedFiles,
            Instant now,
            boolean captured,
            boolean profile);
}
