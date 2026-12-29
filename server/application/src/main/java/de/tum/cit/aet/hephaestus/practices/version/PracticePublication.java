package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.practices.version.Publication.Expectation;
import de.tum.cit.aet.hephaestus.practices.version.Publication.TestState;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;

/**
 * An admin published a version of a practice. A version has at most one publication, which never changes. An erasure
 * clears only who published it.
 */
@Entity
@Immutable
@Table(
        name = "practice_version_publication",
        indexes = {
            @Index(
                    name = "idx_practice_version_publication_practice",
                    columnList = "workspace_id, practice_id, practice_version_id"),
            @Index(
                    name = "idx_practice_version_publication_compared",
                    columnList = "compared_version_id, practice_id, workspace_id"),
            @Index(name = "idx_practice_version_publication_account", columnList = "published_by_account_id")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PracticePublication {
    /** Where the admin decided. */
    public enum Channel {
        WEB,
        MCP,
        /** Nobody decided: the upgrade to workflows replaced a script of the catalog. */
        UPGRADE
    }

    @Id
    @Column(name = "practice_version_id", nullable = false, updatable = false)
    private long practiceVersionId;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;

    @Column(name = "practice_id", nullable = false, updatable = false)
    private long practiceId;

    /** The version that was in use at the publication; null for the first one of a practice. */
    @Column(name = "compared_version_id", updatable = false)
    private @Nullable Long comparedVersionId;

    @Column(name = "published_at", nullable = false, updatable = false)
    private Instant publishedAt;

    @Column(name = "published_by_account_id", updatable = false)
    private @Nullable Long publishedByAccountId;

    @Enumerated(EnumType.STRING)
    @Column(name = "channel", length = 8, nullable = false, updatable = false)
    private Channel channel;

    @Enumerated(EnumType.STRING)
    @Column(name = "test_state", length = 16, nullable = false, updatable = false)
    private TestState testState;

    /** The answer to "Is the expectation the same?", with its reason; null when nobody was asked. */
    @Enumerated(EnumType.STRING)
    @Column(name = "expectation", length = 8, updatable = false)
    private @Nullable Expectation expectation;

    @Column(name = "reason", length = Publication.MAX_REASON, updatable = false)
    private @Nullable String reason;

    PracticePublication(
            long workspaceId,
            long practiceId,
            long practiceVersionId,
            @Nullable Long comparedVersionId,
            Instant publishedAt,
            @Nullable Long publishedByAccountId,
            Channel channel,
            TestState testState,
            @Nullable Expectation expectation,
            @Nullable String reason) {
        this.workspaceId = workspaceId;
        this.practiceId = practiceId;
        this.practiceVersionId = practiceVersionId;
        this.comparedVersionId = comparedVersionId;
        this.publishedAt = publishedAt;
        this.publishedByAccountId = publishedByAccountId;
        this.channel = channel;
        this.testState = testState;
        this.expectation = expectation;
        this.reason = reason;
    }
}
