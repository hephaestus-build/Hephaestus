package de.tum.cit.aet.hephaestus.platform.privacy;

import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationOwned;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.Column;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.ColumnTransformer;
import org.jspecify.annotations.Nullable;

/** Transient identifying scope; completed audit receipts contain no subject identity or content. */
@MappedSuperclass
@Getter
@Setter
public class PersonDataRequest extends OrganizationOwned implements PersonRequest.Delivery {
    @Id
    private UUID id = UUID.randomUUID();

    @Column(name = "administrator_account_id")
    private @Nullable Long administratorAccountId;

    /**
     * Changes through {@link #startErasure}, {@link #fail} and {@link #complete}, and from {@code PREVIEW} to
     * {@code EXPIRED} through the SQL of {@link PersonDataService#expirePreviews}.
     */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    @Setter(AccessLevel.NONE)
    private State state = State.PREVIEW;

    @Column(name = "scope_json", columnDefinition = "text")
    private @Nullable String scopeJson;

    @Column(name = "selections_json", columnDefinition = "text")
    private @Nullable String selectionsJson;

    @Column(name = "counts_json", nullable = false, columnDefinition = "text")
    private String countsJson = "{}";

    @Column(name = "completed_json", nullable = false, columnDefinition = "text")
    private String completedJson = "{}";

    @Column(name = "failure_code", length = 48)
    private @Nullable String failureCode;

    /**
     * The transaction id that the first pass recorded after the admission. The steps start once every transaction up to
     * it has ended ({@link PersonDataOpenWrites}). It names a transaction of this database cluster only.
     */
    @Column(name = "open_writes_bound", columnDefinition = "xid8")
    @ColumnTransformer(write = "?::xid8")
    private @Nullable String openWritesBound;

    /**
     * The database time when a pass selected the person's data again, after the writes that were open at the admission
     * ended. Empty until then, and the steps do not start before.
     */
    @Column(name = "selected_again_at")
    private @Nullable Instant selectedAgainAt;

    /**
     * The copies outside Hephaestus that the request listed for the administrator at the admission, or at a Resume
     * before {@link #selectedAgainAt}, as JSON. A confirmation covers only these. A Resume refuses for any other one
     * and records it here for the next confirmation, and the second selection stops for it ({@link
     * ListedCopies#confirmedAfterRebuild}). Empty in a request that an earlier release admitted.
     *
     * <p>That selection empties it. From then on it holds the places that appeared after the confirmation and that no
     * administrator answered yet ({@link ListedCopies#late}). It locates the person's words, so no completed request
     * keeps it.
     */
    @Column(name = "listed_copies_json", columnDefinition = "text")
    private @Nullable String listedCopiesJson;

    /**
     * Where the person hears that the erasure ended. The confirmation stores it, because a step erases it from the
     * account. {@link #complete} clears it, and the table accepts it only in an open erasure.
     */
    @Column(name = "notice_address", columnDefinition = "text")
    private @Nullable String noticeAddress;

    /** Whether an administrator went on without the confirmation that every listed copy is gone. */
    @Column(name = "copies_unconfirmed", nullable = false)
    private boolean copiesUnconfirmed;

    /** What an erasing request waits for; empty when it does not wait. */
    @Enumerated(EnumType.STRING)
    @Column(name = "waiting_for", length = 32)
    private @Nullable WaitingFor waitingFor;

    /** The database time of the first pass that waited, in this run of the erasure. */
    @Column(name = "waiting_since")
    private @Nullable Instant waitingSince;

    /** When the runner next looks at a waiting request. */
    @Column(name = "next_check_at")
    private @Nullable Instant nextCheckAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt = Instant.now().plusSeconds(172800);

    @Column(name = "completed_at")
    private @Nullable Instant completedAt;

    /**
     * When an instance admin delivered this preview to the person's own data exports. The request stores no
     * copy: each download renders the frozen rows then. The delivery ends when the preview ends.
     */
    @Column(name = "delivered_at")
    @Setter(AccessLevel.NONE)
    private @Nullable Instant deliveredAt;

    @Version
    private long version;

    /**
     * Delivers an open preview to its person, until the preview expires. Returns whether this call delivered it: a
     * second delivery changes nothing.
     */
    @Override
    public boolean deliver(Instant now) {
        if (state != State.PREVIEW) throw new IllegalStateException("Only a preview can be delivered");
        if (deliveredAt != null) return false;
        deliveredAt = now;
        return true;
    }

    @Override
    public boolean isNoticeFollowing() {
        return noticeAddress != null;
    }

    /** Admits the erasure of a preview, or resumes a failed one. */
    public void startErasure(@Nullable Long administratorAccountId) {
        moveTo(State.ERASING);
        this.administratorAccountId = administratorAccountId;
        this.failureCode = null;
        // A wait that has not ended starts again. A restore can bring a bound of another cluster, which never ends.
        if (selectedAgainAt == null) openWritesBound = null;
        stopWaiting();
    }

    /** Stops the erasure until an administrator resumes it. */
    public void fail(String failureCode) {
        moveTo(State.FAILED);
        this.failureCode = failureCode;
        stopWaiting();
    }

    /**
     * Records that the erasure waits for {@code reason}. The wait starts {@code now} unless it already waited, also
     * before a failed pass ({@link #pauseWaiting}); a wait for another reason starts anew.
     */
    public void waitFor(WaitingFor reason, Instant now, Instant nextCheck) {
        if (state != State.ERASING) throw new IllegalStateException("Only an erasing request waits");
        if (waitingSince == null || (waitingFor != null && waitingFor != reason)) waitingSince = now;
        waitingFor = reason;
        nextCheckAt = nextCheck;
    }

    /** Ends the wait. */
    public void stopWaiting() {
        waitingFor = null;
        waitingSince = null;
        nextCheckAt = null;
    }

    /**
     * Ends the wait for a failed pass but keeps its start, so the stuck-erasure alert keeps the wait's first deadline
     * when the next pass waits again.
     */
    public void pauseWaiting() {
        waitingFor = null;
        nextCheckAt = null;
    }

    /** Ends the erasure. The receipt keeps no identifying scope. */
    public void complete(Instant completedAt) {
        moveTo(State.COMPLETE);
        this.completedAt = completedAt;
        this.scopeJson = null;
        this.selectionsJson = null;
        this.listedCopiesJson = null;
        this.noticeAddress = null;
        this.failureCode = null;
        stopWaiting();
    }

    /** Work outside the erasure that an erasing request waits for. */
    @Schema(name = "PersonDataWaitingFor")
    public enum WaitingFor {
        /** Slack has not answered every delete of Hephaestus's own replies yet. */
        SLACK_REPLY_DELETION,
        /** A transaction that was writing when the erasure was admitted has not ended yet. */
        OPEN_WRITES
    }

    private void moveTo(State next) {
        if (!state.canTransitionTo(next)) {
            throw new IllegalStateException("A person data request cannot move from " + state + " to " + next);
        }
        state = next;
    }

    /**
     * {@code EXPIRED} is terminal: {@code expirePreviews} drops the preview data, so an expired request cannot be
     * confirmed. The trigger {@code guard_person_data_request} keeps a completed request complete in the database too.
     */
    public enum State implements Lifecycle<State> {
        PREVIEW,
        ERASING,
        FAILED,
        COMPLETE,
        EXPIRED;

        private static final Map<State, Set<State>> LEGAL = Map.of(
                PREVIEW, Set.of(ERASING, EXPIRED),
                ERASING, Set.of(FAILED, COMPLETE),
                FAILED, Set.of(ERASING),
                COMPLETE, Set.of(),
                EXPIRED, Set.of());

        @Override
        public boolean canTransitionTo(State next) {
            return Objects.requireNonNull(LEGAL.get(this)).contains(next);
        }
    }
}
