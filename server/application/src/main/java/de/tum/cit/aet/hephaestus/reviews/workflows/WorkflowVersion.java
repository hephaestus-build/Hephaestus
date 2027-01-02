package de.tum.cit.aet.hephaestus.reviews.workflows;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** One version of a workflow package: the files that check one or more practices. A row never changes. */
@Entity
@Immutable
@Table(
        name = "workflow_version",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_workflow_version_workspace_id",
                    columnNames = {"id", "workspace_id"}),
            @UniqueConstraint(
                    name = "uk_workflow_version_head",
                    columnNames = {"workspace_id", "workflow_key", "id"}),
            @UniqueConstraint(
                    name = "uk_workflow_version_number",
                    columnNames = {"workspace_id", "workflow_key", "version"}),
            @UniqueConstraint(
                    name = "uk_workflow_version_digest",
                    columnNames = {"workspace_id", "workflow_key", "digest"})
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class WorkflowVersion {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Getter(AccessLevel.NONE)
    private @Nullable Long id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;

    /** The versions of one package share it. */
    @Column(name = "workflow_key", length = 64, nullable = false, updatable = false)
    private String workflowKey;

    @Column(nullable = false, updatable = false)
    private int version;

    /** The SHA-256 of the files and of the versions of the Learning entries that they name ({@link Criteria#digest}). */
    @Column(length = 64, nullable = false, updatable = false)
    private String digest;

    /** Each text by its path, the manifest too. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb", updatable = false)
    private Map<String, String> files;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "runtime_package", columnDefinition = "jsonb", updatable = false)
    private @Nullable JsonNode runtimePackage;

    /** The practice of an admin whose words this version asks about, and the version with these words. */
    @Column(name = "learning_entry_id", updatable = false)
    private @Nullable Long learningEntryId;

    @Column(name = "learning_entry_version_id", updatable = false)
    private @Nullable Long learningEntryVersionId;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private @Nullable Instant createdAt;

    WorkflowVersion(
            long ws, String key, int number, Map<String, String> authored, String hash, @Nullable JsonNode compiled) {
        workspaceId = ws;
        workflowKey = key;
        version = number;
        files = Map.copyOf(authored);
        digest = hash;
        runtimePackage = compiled;
    }

    /** The version that the server makes from a practice. Every later edit by hand gives a version without one. */
    WorkflowVersion(
            long ws,
            String key,
            int number,
            ShippedWorkflows.ForPractice made,
            String hash,
            long learningEntryId,
            long learningEntryVersionId) {
        this(ws, key, number, made.files(), hash, made.compiled());
        this.learningEntryId = learningEntryId;
        this.learningEntryVersionId = learningEntryVersionId;
    }

    /** The kind of work that the version reviews, in the words of the tools. A version without questions has none. */
    Set<String> kinds() {
        var criteria = files.get(WorkflowFiles.CRITERIA);
        if (criteria == null) return Set.of();
        var item =
                JsonMapper.shared().readTree(criteria).path("on").path("item").asString("");
        return Set.of(
                switch (item) {
                    case "pull_request" -> "change";
                    case "thread" -> "conversation";
                    default -> item;
                });
    }

    long getId() {
        return Objects.requireNonNull(id, "Persist the workflow version before reading its id.");
    }
}
