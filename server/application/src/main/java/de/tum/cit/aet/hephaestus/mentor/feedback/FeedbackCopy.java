package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.delivery.action.CommentPlacements.Receipt;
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
import jakarta.persistence.Transient;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.Objects;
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
                    columnNames = {"feedback_id", "position"})
        })
@Getter
@Builder(buildMethodName = "make")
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

    public boolean hasPostingReceipt() {
        return getState() == FeedbackCopyState.POSTED && getPostedAt() != null && getExternalRef() != null;
    }

    public boolean needsRemoval() {
        return located() && "GONE".equals(getWanted());
    }

    public boolean located() {
        return !"GONE".equals(getSeen())
                && getObservedMarker() != null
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
        return placement == null ? null : placement.externalUrl();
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

    /** Build the copy and the initial placement together. Only a conversation has a local receipt. */
    public static class FeedbackCopyBuilder {
        private @Nullable Instant writeSentAt;
        private @Nullable String writeMarker;
        private @Nullable String externalRef;
        private @Nullable String externalUrl;
        private @Nullable String threadRef;
        private @Nullable String editedRef;
        private @Nullable String editedUrl;
        private @Nullable String observedKey;
        private @Nullable String observedMarker;

        public FeedbackCopyBuilder state(FeedbackCopyState value) {
            chatState = value;
            return this;
        }

        public FeedbackCopyBuilder readback(@Nullable FeedbackCopyReadback value) {
            chatReadback = value;
            return this;
        }

        public FeedbackCopyBuilder lastError(@Nullable String value) {
            chatLastError = value;
            return this;
        }

        public FeedbackCopyBuilder writeStartedAt(@Nullable Instant value) {
            chatWriteStartedAt = value;
            return this;
        }

        public FeedbackCopyBuilder writeSentAt(@Nullable Instant value) {
            writeSentAt = value;
            return this;
        }

        public FeedbackCopyBuilder writeKey(@Nullable String value) {
            chatWriteKey = value;
            return this;
        }

        public FeedbackCopyBuilder writeMarker(@Nullable String value) {
            writeMarker = value;
            return this;
        }

        public FeedbackCopyBuilder externalRef(@Nullable String value) {
            externalRef = value;
            return this;
        }

        public FeedbackCopyBuilder externalUrl(@Nullable String value) {
            externalUrl = value;
            return this;
        }

        public FeedbackCopyBuilder threadRef(@Nullable String value) {
            threadRef = value;
            return this;
        }

        public FeedbackCopyBuilder editedRef(@Nullable String value) {
            editedRef = value;
            return this;
        }

        public FeedbackCopyBuilder editedUrl(@Nullable String value) {
            editedUrl = value;
            return this;
        }

        public FeedbackCopyBuilder observedKey(@Nullable String value) {
            observedKey = value;
            return this;
        }

        public FeedbackCopyBuilder observedMarker(@Nullable String value) {
            observedMarker = value;
            return this;
        }

        public FeedbackCopyBuilder postedAt(@Nullable Instant value) {
            chatPostedAt = value;
            return this;
        }

        public FeedbackCopy build() {
            var copy = make();
            if (kind != FeedbackCopyKind.CHAT_TURN) {
                var initial = chatState == null ? FeedbackCopyState.PLANNED : chatState;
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
                copy.placement = new Receipt(
                        workspaceId,
                        id,
                        feedbackId,
                        wanted,
                        chatReadback == FeedbackCopyReadback.TRANSIENT ? "UNKNOWN" : seen,
                        initial.name(),
                        chatReadback == null ? null : chatReadback.name(),
                        chatLastError,
                        providerReason ? Objects.requireNonNull(stopReason).name() : null,
                        chatWriteStartedAt,
                        writeSentAt,
                        chatWriteKey,
                        writeMarker,
                        externalRef,
                        externalUrl,
                        threadRef,
                        editedRef,
                        editedUrl,
                        observedKey,
                        observedMarker,
                        chatPostedAt);
                if (providerReason) copy.stopReason = null;
                copy.chatState = null;
                copy.chatWriteKey = null;
                copy.chatLastError = null;
                copy.chatPostedAt = null;
                copy.chatReadback = null;
                copy.chatWriteStartedAt = null;
            }
            return copy;
        }
    }
    /**
     * Whether another try can still remove this copy from the work: the provider did not confirm the removal, or it
     * kept a copy of another account from the current one, which ends when the workspace uses that account again. A
     * retracted copy needs another try only after a restore that the provider did not confirm.
     */
    boolean removalRetryable() {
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
