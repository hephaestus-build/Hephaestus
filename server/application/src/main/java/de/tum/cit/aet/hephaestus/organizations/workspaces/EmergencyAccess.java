package de.tum.cit.aet.hephaestus.organizations.workspaces;

import jakarta.persistence.CheckConstraint;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** The target organization retains the access and its times after access ends. */
@Entity
@Table(
        name = "emergency_access",
        check =
                @CheckConstraint(
                        name = "ck_emergency_access",
                        constraint =
                                "(instance_admin_id IS NULL) = (reason IS NULL) AND length(trim(reason)) > 0 AND expires_at = started_at + interval '1 hour' "
                                        + "AND (ended_at IS NULL OR ended_at >= started_at)"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class EmergencyAccess {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private long id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;

    /** Null after the erasure of the instance admin, and so is the reason. */
    @Column(name = "instance_admin_id", updatable = false)
    private @Nullable Long instanceAdminId;

    @Column(updatable = false, length = 500)
    private @Nullable String reason;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "ended_at")
    private @Nullable Instant endedAt;

    EmergencyAccess(Workspace workspace, long adminId, String reason, Instant now) {
        if (workspace.isPersonal() || workspace.getId() == null || adminId <= 0) {
            throw new IllegalArgumentException("Emergency access requires a team workspace and an instance admin");
        }
        if (reason.isBlank() || reason.length() > 500) throw new IllegalArgumentException("Give a reason for access");
        workspaceId = workspace.getId();
        instanceAdminId = adminId;
        this.reason = reason.strip();
        startedAt = now;
        expiresAt = now.plus(Duration.ofHours(1));
    }

    boolean active(Instant now) {
        return endedAt == null && !now.isBefore(startedAt) && now.isBefore(expiresAt);
    }

    void end(Instant now) {
        if (active(now)) endedAt = now;
    }
}
