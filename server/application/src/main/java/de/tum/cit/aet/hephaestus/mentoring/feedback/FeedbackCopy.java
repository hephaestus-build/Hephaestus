package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.actions.action.CommentPlacements.Receipt;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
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
                    columnNames = {"feedback_id", "position"})
        })
@Getter
@NoArgsConstructor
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

    @Transient
    @Setter(AccessLevel.PACKAGE)
    private @Nullable Receipt placement;

    @Enumerated(EnumType.STRING)
    @Column(name = "chat_state", length = 16)
    private @Nullable FeedbackCopyState chatState;

    @Enumerated(EnumType.STRING)
    @Column(name = "chat_readback", length = 16)
    private @Nullable FeedbackCopyReadback chatReadback;

    @Column(name = "chat_last_error", length = 512)
    private @Nullable String chatLastError;

    @Column(name = "chat_write_started_at")
    private @Nullable Instant chatWriteStartedAt;

    @Column(name = "chat_write_key", columnDefinition = "TEXT")
    private @Nullable String chatWriteKey;

    /** The Slack receipt or search location of this claim, and any earlier post that Slack did not confirm. */
    @Column(name = "chat_locator", columnDefinition = "TEXT", updatable = false)
    private @Nullable String chatLocator;

    @Column(name = "chat_earlier", columnDefinition = "TEXT", updatable = false)
    private @Nullable String chatEarlier;

    @Column(name = "chat_posted_at")
    private @Nullable Instant chatPostedAt;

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

    /** Build the copy and the initial placement together. Only a conversation has a local receipt. */
    @Builder
    private FeedbackCopy(
            UUID id,
            long workspaceId,
            UUID feedbackId,
            FeedbackCopyKind kind,
            int position,
            @Nullable String body,
            @Nullable String path,
            @Nullable Integer startLine,
            @Nullable Integer endLine,
            @Nullable CitationSide side,
            @Nullable FeedbackStopReason stopReason,
            @Nullable Instant removalAskedAt,
            @Nullable UUID conversationTurnId,
            @Nullable UUID conversationEntryId,
            Instant createdAt,
            @Nullable FeedbackCopyState state,
            @Nullable FeedbackCopyReadback readback,
            @Nullable String lastError,
            @Nullable Instant writeStartedAt,
            @Nullable Instant writeSentAt,
            @Nullable String writeKey,
            @Nullable String writeMarker,
            @Nullable String externalRef,
            @Nullable String externalUrl,
            @Nullable String threadRef,
            @Nullable String editedRef,
            @Nullable String editedUrl,
            @Nullable String observedKey,
            @Nullable String observedMarker,
            @Nullable Instant postedAt) {
        this.id = id;
        this.workspaceId = workspaceId;
        this.feedbackId = feedbackId;
        this.kind = kind;
        this.position = position;
        this.body = body;
        this.path = path;
        this.startLine = startLine;
        this.endLine = endLine;
        this.side = side;
        this.stopReason = stopReason;
        this.removalAskedAt = removalAskedAt;
        this.conversationTurnId = conversationTurnId;
        this.conversationEntryId = conversationEntryId;
        this.createdAt = createdAt;
        if (kind == FeedbackCopyKind.CHAT_TURN) {
            chatState = state;
            chatReadback = readback;
            chatLastError = lastError;
            chatWriteStartedAt = writeStartedAt;
            chatWriteKey = writeKey;
            chatPostedAt = postedAt;
            return;
        }

        var initial = state == null ? FeedbackCopyState.PLANNED : state;
        String seen = switch (initial) {
            case POSTED -> "PRESENT";
            case RETRACTED -> "GONE";
            case WRITE_STARTED -> "UNKNOWN";
            default -> "NOTHING";
        };
        boolean providerReason = initial != FeedbackCopyState.WITHHELD
                && (stopReason == FeedbackStopReason.DELIVERY_UNCONFIRMED
                        || stopReason == FeedbackStopReason.WRITTEN_BY_ANOTHER_ACCOUNT);
        String wanted = removalAskedAt != null
                        || initial == FeedbackCopyState.RETRACTED
                        || stopReason == FeedbackStopReason.RESULT_MARKED_INCORRECT
                        || stopReason == FeedbackStopReason.REACTED_DISAGREE
                ? "GONE"
                : "PRESENT";
        placement = new Receipt(
                workspaceId,
                id,
                feedbackId,
                wanted,
                readback == FeedbackCopyReadback.TRANSIENT ? "UNKNOWN" : seen,
                initial.name(),
                readback == null ? null : readback.name(),
                lastError,
                providerReason ? Objects.requireNonNull(stopReason).name() : null,
                writeStartedAt,
                writeSentAt,
                writeKey,
                writeMarker,
                externalRef,
                externalUrl,
                threadRef,
                editedRef,
                editedUrl,
                observedKey,
                observedMarker,
                postedAt);
        if (providerReason) this.stopReason = null;
    }

    public FeedbackCopyState getState() {
        return kind == FeedbackCopyKind.CHAT_TURN
                ? Objects.requireNonNull(chatState)
                : FeedbackCopyState.valueOf(Objects.requireNonNull(placement).state());
    }

    public @Nullable FeedbackCopyReadback getReadback() {
        String value = placement == null ? null : placement.readback();
        return value == null ? chatReadback : FeedbackCopyReadback.valueOf(value);
    }

    public @Nullable FeedbackStopReason getStopReason() {
        String effect = placement == null ? null : placement.stopReason();
        return effect == null ? stopReason : FeedbackStopReason.valueOf(effect);
    }

    /** Keep the receipt for deduplication even when the provider no longer has the comment. */
    public boolean deletedOnWork() {
        return getState() == FeedbackCopyState.POSTED && "GONE".equals(getSeen());
    }

    /** Staff can distinguish a removed comment from one that still carries the feedback. */
    public FeedbackCopyState shownState() {
        return deletedOnWork() ? FeedbackCopyState.RETRACTED : getState();
    }

    public boolean hasPostingReceipt() {
        return !deletedOnWork()
                && getState() == FeedbackCopyState.POSTED
                && getPostedAt() != null
                && getExternalRef() != null;
    }

    public boolean needsRemoval() {
        return located() && "GONE".equals(getWanted());
    }

    public boolean located() {
        return !"GONE".equals(getSeen())
                && (getObservedMarker() != null
                        || (getWriteStartedAt() != null && getReadback() != FeedbackCopyReadback.ABSENT))
                && getExternalRef() == null
                && getEditedRef() != null;
    }

    public @Nullable String getWanted() {
        return placement == null ? null : placement.wanted();
    }

    public @Nullable String getSeen() {
        return placement == null ? null : placement.seen();
    }

    public @Nullable String getLastError() {
        return placement == null ? chatLastError : placement.lastError();
    }

    public @Nullable Instant getWriteStartedAt() {
        return placement == null ? chatWriteStartedAt : placement.writeStartedAt();
    }

    public @Nullable Instant getWriteSentAt() {
        return placement == null ? null : placement.writeSentAt();
    }

    public @Nullable String getWriteKey() {
        return placement == null ? chatWriteKey : placement.writeKey();
    }

    public @Nullable String getWriteMarker() {
        return placement == null ? null : placement.writeMarker();
    }

    public @Nullable String getExternalRef() {
        return placement == null ? null : placement.externalRef();
    }

    public @Nullable String getExternalUrl() {
        return placement == null || deletedOnWork() ? null : placement.externalUrl();
    }

    public @Nullable String getThreadRef() {
        return placement == null ? null : placement.threadRef();
    }

    public @Nullable String getEditedRef() {
        return placement == null ? null : placement.editedRef();
    }

    public @Nullable String getEditedUrl() {
        return placement == null ? null : placement.editedUrl();
    }

    public @Nullable String getObservedKey() {
        return placement == null ? null : placement.observedKey();
    }

    public @Nullable String getObservedMarker() {
        return placement == null ? null : placement.observedMarker();
    }

    public @Nullable Instant getPostedAt() {
        return placement == null ? chatPostedAt : placement.postedAt();
    }

    /**
     * Whether another try can still remove this copy from the work: the provider did not confirm the removal, or it
     * kept a copy of another account from the current one, which ends when the workspace uses that account again. A
     * retracted copy needs another try only after a restore that the provider did not confirm.
     */
    boolean removalRetryable() {
        if (deletedOnWork()) return false;
        if (located()) return correctionRetryable();
        if (getExternalRef() == null) return false;
        return getState() == FeedbackCopyState.POSTED ? correctionRetryable() : restoreUnconfirmed();
    }

    /**
     * Whether the words of this retracted copy can still be on the work: the provider did not confirm a restore, or the
     * developer asked to remove a comment that was only edited before.
     */
    public boolean restoreUnconfirmed() {
        return getState() == FeedbackCopyState.RETRACTED && getReadback() == FeedbackCopyReadback.TRANSIENT;
    }

    /** Whether an earlier public review communicated this copy's advice. */
    boolean countsAsSaidOnWork() {
        return getPostedAt() != null
                && (getState() == FeedbackCopyState.POSTED
                        || (getState() == FeedbackCopyState.RETRACTED
                                && (getRemovalAskedAt() != null || restoreUnconfirmed())));
    }

    /** Whether a write of this copy may have reached the provider and nothing has settled it: only a check can. */
    boolean visibilityUnknown() {
        return getState() == FeedbackCopyState.WRITE_STARTED
                && getPostedAt() == null
                && getExternalRef() == null
                && getReadback() != FeedbackCopyReadback.ABSENT;
    }

    /**
     * Whether a write of this new comment started and a complete read then did not find it. The comment can have been
     * on the work, and a person can have removed it, so nobody knows whether the developer saw it. An edit is not such
     * a copy: its comment was there before the edit.
     */
    public boolean postNotFound() {
        return getState() == FeedbackCopyState.FAILED
                && kind != FeedbackCopyKind.CHAT_TURN
                && getWriteStartedAt() != null
                && getReadback() == FeedbackCopyReadback.ABSENT
                && getEditedRef() == null;
    }

    /** Whether the last correction of this copy ended without an answer that is final. */
    boolean correctionRetryable() {
        return getReadback() == FeedbackCopyReadback.TRANSIENT
                || getStopReason() == FeedbackStopReason.WRITTEN_BY_ANOTHER_ACCOUNT;
    }
}
