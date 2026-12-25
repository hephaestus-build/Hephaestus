package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.jspecify.annotations.Nullable;

@Entity
@Table(
        name = "feedback_copy",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_feedback_copy_workspace_id",
                    columnNames = {"id", "workspace_id"}),
            @UniqueConstraint(
                    name = "uk_feedback_copy_position",
                    columnNames = {"feedback_id", "position"}),
            @UniqueConstraint(
                    name = "uk_feedback_copy_external",
                    columnNames = {"feedback_id", "external_ref"})
        })
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class FeedbackCopy {

    @Id
    @Column(name = "id", nullable = false, columnDefinition = "UUID")
    private UUID id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "feedback_id", nullable = false, columnDefinition = "UUID")
    private UUID feedbackId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, length = 16)
    private FeedbackCopyKind kind;

    @Column(name = "position", nullable = false)
    private int position;

    @Column(name = "body", nullable = true, columnDefinition = "TEXT")
    private @Nullable String body;

    /**
     * The signed provenance record of a note's own {@link #body}, made when the feedback was prepared. A summary posts
     * its feedback's body, so it carries {@link Feedback#getProvenance()} instead. Only {@link FeedbackLedgerRecorder}
     * sets it, as for {@link Feedback#getProvenance()}.
     */
    @Column(name = "provenance", nullable = true, columnDefinition = "TEXT")
    @Setter(AccessLevel.PACKAGE)
    private @Nullable String provenance;

    @Column(name = "path", nullable = true, columnDefinition = "TEXT")
    private @Nullable String path;

    @Column(name = "start_line", nullable = true)
    private @Nullable Integer startLine;

    @Column(name = "end_line", nullable = true)
    private @Nullable Integer endLine;

    @Enumerated(EnumType.STRING)
    @Column(name = "side", nullable = true, length = 3)
    private @Nullable CitationSide side;

    @Enumerated(EnumType.STRING)
    @Column(name = "stop_reason", nullable = true, length = 48)
    private @Nullable FeedbackStopReason stopReason;

    @Enumerated(EnumType.STRING)
    @Column(name = "readback", nullable = true, length = 16)
    private @Nullable FeedbackCopyReadback readback;

    @Column(name = "last_error", nullable = true, length = 512)
    private @Nullable String lastError;

    @Enumerated(EnumType.STRING)
    @ColumnDefault("'PLANNED'")
    @Column(name = "state", nullable = false, length = 16)
    private FeedbackCopyState state;

    @Column(name = "write_started_at", nullable = true)
    private @Nullable Instant writeStartedAt;

    /**
     * When the latest provider write of this copy's package was sent: a staged draft or the notifying write. A request
     * may still land after its answer was lost, so readback proves the copy absent only from a read that starts once
     * {@code FeedbackSendTransactions#WRITE_SETTLED} passed.
     */
    @Column(name = "write_sent_at", nullable = true)
    private @Nullable Instant writeSentAt;

    @Column(name = "write_key", nullable = true, columnDefinition = "TEXT")
    private @Nullable String writeKey;

    @Column(name = "write_marker", nullable = true, columnDefinition = "TEXT")
    @Setter(AccessLevel.PACKAGE)
    private @Nullable String writeMarker;

    @Column(name = "external_ref", nullable = true, columnDefinition = "TEXT")
    private @Nullable String externalRef;

    @Column(name = "thread_ref", nullable = true, columnDefinition = "TEXT")
    private @Nullable String threadRef;

    @Column(name = "external_url", nullable = true, columnDefinition = "TEXT")
    private @Nullable String externalUrl;

    /**
     * The comment that this copy's write edits, stored when the write starts. The provider may have applied the edit or
     * not, so the comment holds the old or the new words. {@link #externalRef} stays empty until a read proves the edit.
     */
    @Column(name = "edited_ref", nullable = true, columnDefinition = "TEXT")
    private @Nullable String editedRef;

    @Column(name = "edited_url", nullable = true, columnDefinition = "TEXT")
    private @Nullable String editedUrl;

    /**
     * When the developer asked to have this comment removed from the work. Nothing clears it, so no later write puts the
     * comment back.
     */
    @Column(name = "removal_asked_at", nullable = true)
    private @Nullable Instant removalAskedAt;

    /** The Hephaestus turn whose attempt claimed this conversation copy ({@code show_feedback}). */
    @Column(name = "conversation_turn_id", nullable = true, columnDefinition = "UUID")
    private @Nullable UUID conversationTurnId;

    /** The Hephaestus answer that showed this conversation copy, recorded at settle. */
    @Column(name = "conversation_entry_id", nullable = true, columnDefinition = "UUID")
    private @Nullable UUID conversationEntryId;

    @ColumnDefault("CURRENT_TIMESTAMP")
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "posted_at", nullable = true)
    private @Nullable Instant postedAt;

    /**
     * Whether another try can still remove this copy from the work: the provider did not confirm the removal, or it
     * kept a copy of another account from the current one, which ends when the workspace uses that account again. A
     * retracted copy needs another try only after a restore that the provider did not confirm.
     */
    boolean removalRetryable() {
        if (externalRef == null) return false;
        return state == FeedbackCopyState.POSTED ? correctionRetryable() : restoreUnconfirmed();
    }

    /**
     * Whether the words of this retracted copy can still be on the work: the provider did not confirm a restore, or the
     * developer asked to remove a comment that was only edited before.
     */
    public boolean restoreUnconfirmed() {
        return state == FeedbackCopyState.RETRACTED && readback == FeedbackCopyReadback.TRANSIENT;
    }

    /** Whether a write of this copy may have reached the provider and nothing has settled it: only a check can. */
    boolean visibilityUnknown() {
        return state == FeedbackCopyState.WRITE_STARTED
                && postedAt == null
                && externalRef == null
                && readback != FeedbackCopyReadback.ABSENT;
    }

    /**
     * Whether a write of this new comment started and a complete read then did not find it. The comment can have been
     * on the work, and a person can have removed it, so nobody knows whether the developer saw it. An edit is not such
     * a copy: its comment was there before the edit.
     */
    public boolean postNotFound() {
        return state == FeedbackCopyState.FAILED
                && kind != FeedbackCopyKind.CHAT_TURN
                && writeStartedAt != null
                && readback == FeedbackCopyReadback.ABSENT
                && editedRef == null;
    }

    /** Whether the last correction of this copy ended without an answer that is final. */
    boolean correctionRetryable() {
        return readback == FeedbackCopyReadback.TRANSIENT
                || stopReason == FeedbackStopReason.WRITTEN_BY_ANOTHER_ACCOUNT;
    }
}
