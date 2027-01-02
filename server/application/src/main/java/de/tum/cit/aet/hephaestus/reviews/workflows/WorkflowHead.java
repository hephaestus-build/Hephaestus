package de.tum.cit.aet.hephaestus.reviews.workflows;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import lombok.Getter;
import org.hibernate.annotations.ColumnDefault;
import org.jspecify.annotations.Nullable;

@Entity
@Table(name = "workflow_head")
@IdClass(WorkflowHead.Id.class)
@Getter
class WorkflowHead {
    @jakarta.persistence.Id
    @Column(name = "workspace_id")
    private long workspaceId;

    @jakarta.persistence.Id
    @Column(name = "workflow_key", length = 64)
    private String workflowKey;

    @Column(name = "active_version_id")
    private @Nullable Long activeVersionId;

    @Column(name = "draft_version_id")
    private @Nullable Long draftVersionId;

    /** The version that an admin turned off. Reviews owns when it is on again. */
    @Column(name = "off_version_id")
    private @Nullable Long offVersionId;

    @Column(name = "active_blocked_reason", length = 32)
    private @Nullable String activeBlockedReason;

    @Column(name = "draft_blocked_reason", length = 32)
    private @Nullable String draftBlockedReason;

    @Column(name = "setting_revision", nullable = false)
    private long settingRevision;

    @ColumnDefault("0")
    @Column(name = "draft_revision", nullable = false)
    private long draftRevision;

    void draft(long id) {
        draftRevision++;
        draftVersionId = id;
        draftBlockedReason = null;
    }

    void adopt(long id) {
        activeVersionId = id;
        offVersionId = null;
        activeBlockedReason = null;
    }

    long advance() {
        return ++settingRevision;
    }

    record Id(long workspaceId, String workflowKey) implements Serializable {}
}
