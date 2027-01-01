package de.tum.cit.aet.hephaestus.context.commands.action;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** A workspace's completed read of a provider target for one restore. Writes use the restore check store. */
@Entity
@Table(name = "restore_target_read")
@IdClass(RestoreTargetRead.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class RestoreTargetRead {
    @Id
    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Id
    @Column(name = "provider_target", nullable = false, columnDefinition = "TEXT")
    private String providerTarget;

    @Id
    @Column(name = "barrier_held_since", nullable = false)
    private Instant barrierHeldSince;

    @Column(name = "read_at", nullable = false)
    private Instant readAt;

    public record Key(long workspaceId, String providerTarget, Instant barrierHeldSince) implements Serializable {}
}
