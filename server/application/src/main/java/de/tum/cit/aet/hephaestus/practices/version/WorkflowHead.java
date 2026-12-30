package de.tum.cit.aet.hephaestus.practices.version;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import lombok.Getter;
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

    @Column(name = "active_blocked_reason", length = 32)
    private @Nullable String activeBlockedReason;

    @Column(name = "draft_blocked_reason", length = 32)
    private @Nullable String draftBlockedReason;

    @Column(name = "setting_revision")
    private long settingRevision;

    record Id(long workspaceId, String workflowKey) implements Serializable {}
}
