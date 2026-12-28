package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeVersionFacts;
import jakarta.persistence.Column;
import jakarta.persistence.ConstraintMode;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.GeneratedColumn;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.generator.EventType;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

@Entity
@Immutable
@Table(
        name = "practice_version",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_practice_version_workspace_id",
                    columnNames = {"id", "workspace_id"}),
            @UniqueConstraint(
                    name = "uk_practice_version_owner",
                    columnNames = {"id", "practice_id", "workspace_id"}),
            @UniqueConstraint(
                    name = "uk_practice_version_number",
                    columnNames = {"practice_id", "number"})
        },
        indexes = @Index(name = "idx_practice_version_workflow", columnList = "workflow_version_id, workspace_id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@ToString
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class PracticeVersion {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @EqualsAndHashCode.Include
    private @Nullable Long id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
            name = "practice_id",
            nullable = false,
            updatable = false,
            foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
    @ToString.Exclude
    private Practice practice;

    @Column(nullable = false, updatable = false)
    private int number;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb", updatable = false)
    @ToString.Exclude
    @Getter(AccessLevel.NONE)
    private JsonNode definition;

    @GeneratedColumn("(definition ->> 'name')::varchar(128)")
    @Column(length = 128, insertable = false, updatable = false, options = "STORED")
    private @Nullable String name;

    @GeneratedColumn("practice_review_digest(definition)")
    @Column(
            name = "review_digest",
            length = 96,
            nullable = false,
            insertable = false,
            updatable = false,
            options = "STORED")
    @Getter(AccessLevel.NONE)
    private @Nullable String reviewDigest;

    @Column(name = "created_by_account_id", updatable = false)
    private @Nullable Long createdByAccountId;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    @ColumnDefault("CURRENT_TIMESTAMP")
    @Getter(AccessLevel.NONE)
    private @Nullable Instant createdAt;

    public Instant getCreatedAt() {
        return Objects.requireNonNull(createdAt, "Persist the practice version before reading its creation time.");
    }

    /**
     * Whether this version was saved as a proposal, beside the practice's current version. It can come into use once it is
     * published. The history leaves it out until then (ADR 0118 decision 7). The column is called {@code tried}, but it
     * says nothing about a trial.
     */
    @ColumnDefault("false")
    @Column(name = "tried", nullable = false, updatable = false)
    private boolean proposed;

    /**
     * When an admin took this proposed version out of the proposals; null while it waits there. Saving the same definition
     * again clears it. The version and its trials stay either way.
     */
    @Column(name = "dismissed_at", updatable = false)
    private @Nullable Instant dismissedAt;

    /**
     * The commit that the definition was read at, when it came from a repository; null for every other version. No
     * version gets one now (ADR 0199).
     */
    @Column(name = "source_commit", length = 64, insertable = false, updatable = false)
    private @Nullable String sourceCommit;

    /**
     * The domain-qualified key of the practice (ADR 0130): {@code <domain>/<key>} from the catalog, or
     * {@code local/<workspace>/<practice>}. Every write sets it; the column stays nullable only so that the upgrade can fill
     * the versions that exist before it.
     */
    @Column(name = "identity_key", length = 160, updatable = false)
    private @Nullable String identityKey;

    /** What this version judges: versions of one key and one class judge the same thing. Set with the key. */
    @Column(name = "comparability_class", length = 96, updatable = false)
    private @Nullable String comparabilityClass;

    /**
     * What this version expects: versions of one practice with the same key expect the same. The value is the id of the
     * first of them, which can be gone by now. The database gives a new version the key of a version with its review
     * digest and package: the current one, or else the one that was in use last. Without one it gets its own id. Its
     * publication can still change that.
     */
    @Generated(event = EventType.INSERT)
    @Column(name = "meaning_key", nullable = false, insertable = false, updatable = false)
    @Getter(AccessLevel.NONE)
    private @Nullable Long meaningKey;

    /** The workflow package that checks this version, and the practice inside it. Both are null, or neither. */
    @Column(name = "workflow_version_id", updatable = false)
    @Getter(AccessLevel.NONE)
    private @Nullable Long workflowVersionId;

    @Column(name = "workflow_practice_key", length = 64, updatable = false)
    @Getter(AccessLevel.NONE)
    private @Nullable String workflowPracticeKey;

    public @Nullable WorkflowPin getWorkflow() {
        return workflowVersionId == null
                ? null
                : new WorkflowPin(workflowVersionId, Objects.requireNonNull(workflowPracticeKey));
    }

    /** Keep this immutable instance in sync with the publication's SQL update in the same transaction. */
    void publishedWithKey(long key) {
        meaningKey = key;
    }

    public long getMeaningKey() {
        return Objects.requireNonNull(meaningKey, "Persist the practice version before reading its meaning key.");
    }

    public String getReviewDigest() {
        return Objects.requireNonNull(
                reviewDigest, "Persist the practice version before reading its generated digest.");
    }

    /** The record copies the stored definition once and protects it on each read. */
    public PracticeVersionFacts reviewFacts() {
        return new PracticeVersionFacts(
                workspaceId,
                Objects.requireNonNull(id),
                practice.getId(),
                practice.getSlug(),
                number,
                name,
                getReviewDigest(),
                getMeaningKey(),
                definition);
    }

    public JsonNode getDefinition() {
        return definition.deepCopy();
    }

    public PracticeVersion(
            Practice practice,
            int number,
            JsonNode definition,
            @Nullable Long createdByAccountId,
            boolean proposed,
            String identityKey,
            String comparabilityClass,
            @Nullable WorkflowPin workflow) {
        this(practice, number, definition, createdByAccountId, proposed, identityKey, comparabilityClass);
        if (workflow != null) {
            this.workflowVersionId = workflow.workflowVersionId();
            this.workflowPracticeKey = workflow.practiceKey();
        }
    }

    public PracticeVersion(
            Practice practice,
            int number,
            JsonNode definition,
            @Nullable Long createdByAccountId,
            boolean proposed,
            String identityKey,
            String comparabilityClass) {
        this.identityKey = Objects.requireNonNull(identityKey);
        this.comparabilityClass = Objects.requireNonNull(comparabilityClass);
        this.proposed = proposed;
        this.practice = Objects.requireNonNull(practice);
        this.workspaceId = Objects.requireNonNull(practice.getWorkspace().getId());
        if (number < 1 || !definition.isObject()) {
            throw new IllegalArgumentException("A practice version needs a positive number and a definition.");
        }
        this.number = number;
        this.definition = definition.deepCopy();
        this.createdByAccountId = createdByAccountId;
    }

    /** A version from before workflows keeps its script as history. A save refuses one, and nothing runs it. */
    public boolean hasScript() {
        return definition.path("script").isString();
    }
}
