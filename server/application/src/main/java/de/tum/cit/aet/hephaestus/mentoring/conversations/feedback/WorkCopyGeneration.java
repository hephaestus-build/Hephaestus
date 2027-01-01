package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.io.Serializable;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@Entity
@IdClass(WorkCopyGeneration.Key.class)
@Table(
        name = "work_copy_generation",
        indexes = @Index(name = "idx_work_copy_generation_account", columnList = "account_id"))
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class WorkCopyGeneration {
    @Id
    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Id
    @Column(name = "copy_lane", nullable = false, columnDefinition = "TEXT")
    private String copyLane;

    @Column(name = "account_id", nullable = false)
    private long accountId;

    @Column(name = "last_generation", nullable = false)
    private int lastGeneration;

    record Key(long workspaceId, String copyLane) implements Serializable {}
}
