package de.tum.cit.aet.hephaestus.reviews.calibration.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonOwned;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

@Entity
@PersonOwned
@Table(name = "workflow_conversation")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class WorkflowConversation {
    @Id
    private UUID id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "account_id", nullable = false)
    private long accountId;

    @Column(name = "workflow_key", nullable = false, length = 64)
    private String workflowKey;

    private @Nullable UUID caseId;
    private @Nullable UUID sourceRun;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private boolean stopped;

    WorkflowConversation(
            UUID id, long ws, long account, String key, @Nullable UUID saved, @Nullable UUID run, Instant at) {
        this.id = id;
        workspaceId = ws;
        accountId = account;
        workflowKey = key;
        caseId = saved;
        sourceRun = run;
        createdAt = at;
    }

    void stop(boolean stop) {
        stopped = stop;
    }
}
