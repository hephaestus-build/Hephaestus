package de.tum.cit.aet.hephaestus.platform.audit.spi;

import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * What a producer hands {@link de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog}. A parameter object rather than a fluent builder:
 * the transactional guarantee lives on the port's proxied bean method, and a builder's terminal call
 * would run on a plain object that no Spring proxy advises.
 *
 * @param entityType the kind of resource that changed
 * @param entityId the resource's immutable key: normally its numeric ID, or the immutable catalog slug
 * @param workspaceId the owning workspace, or null for instance-curated catalog entries
 * @param before     state prior to the change; {@code null} for {@link ConfigAuditAction#CREATED}
 * @param after      state after the change; {@code null} for {@link ConfigAuditAction#DELETED}
 */
public record ConfigAuditEntry(
        ConfigAuditEntityType entityType,
        String entityId,
        @Nullable Long workspaceId,
        @Nullable ConfigAuditSnapshot before,
        @Nullable ConfigAuditSnapshot after) {
    public ConfigAuditEntry {
        if (before == null && after == null) {
            throw new IllegalArgumentException("config audit entry needs at least one of before/after");
        }
    }

    public static ConfigAuditEntry created(
            ConfigAuditEntityType entityType, Object entityId, Long workspaceId, ConfigAuditSnapshot after) {
        return new ConfigAuditEntry(
                entityType,
                String.valueOf(entityId),
                Objects.requireNonNull(workspaceId, "workspaceId"),
                null,
                requireSnapshot(after, "after"));
    }

    public static ConfigAuditEntry updated(
            ConfigAuditEntityType entityType,
            Object entityId,
            Long workspaceId,
            ConfigAuditSnapshot before,
            ConfigAuditSnapshot after) {
        // Both sides are required: jspecify nullness is not enforced at runtime, so a producer that
        // captured `before` after the mutation (or not at all) would otherwise silently downgrade an
        // UPDATE to a CREATED row with no prior state — and skip no-op suppression while doing it.
        return new ConfigAuditEntry(
                entityType,
                String.valueOf(entityId),
                Objects.requireNonNull(workspaceId, "workspaceId"),
                requireSnapshot(before, "before"),
                requireSnapshot(after, "after"));
    }

    public static ConfigAuditEntry deleted(
            ConfigAuditEntityType entityType, Object entityId, Long workspaceId, ConfigAuditSnapshot before) {
        return new ConfigAuditEntry(
                entityType,
                String.valueOf(entityId),
                Objects.requireNonNull(workspaceId, "workspaceId"),
                requireSnapshot(before, "before"),
                null);
    }

    public static ConfigAuditEntry instanceCreated(
            ConfigAuditEntityType entityType, Object entityId, ConfigAuditSnapshot after) {
        return new ConfigAuditEntry(entityType, String.valueOf(entityId), null, null, requireSnapshot(after, "after"));
    }

    public static ConfigAuditEntry instanceUpdated(
            ConfigAuditEntityType entityType, Object entityId, ConfigAuditSnapshot before, ConfigAuditSnapshot after) {
        return new ConfigAuditEntry(
                entityType,
                String.valueOf(entityId),
                null,
                requireSnapshot(before, "before"),
                requireSnapshot(after, "after"));
    }

    public static ConfigAuditEntry instanceDeleted(
            ConfigAuditEntityType entityType, Object entityId, ConfigAuditSnapshot before) {
        return new ConfigAuditEntry(
                entityType, String.valueOf(entityId), null, requireSnapshot(before, "before"), null);
    }

    private static ConfigAuditSnapshot requireSnapshot(@Nullable ConfigAuditSnapshot snapshot, String side) {
        if (snapshot == null) {
            throw new IllegalArgumentException("config audit entry is missing its '" + side + "' snapshot");
        }
        return snapshot;
    }

    public ConfigAuditAction action() {
        if (before == null) {
            return ConfigAuditAction.CREATED;
        }
        return after == null ? ConfigAuditAction.DELETED : ConfigAuditAction.UPDATED;
    }
}
