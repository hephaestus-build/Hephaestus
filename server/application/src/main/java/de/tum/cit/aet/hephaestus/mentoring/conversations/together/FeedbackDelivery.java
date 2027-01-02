package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** One line of an item's feedback plan: one problem, told to one person in one place, and how far that is. */
@Entity
@Table(name = "feedback_delivery", indexes = @Index(name = "idx_feedback_delivery_account", columnList = "account_id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class FeedbackDelivery {
    @Embeddable
    record Id(
            @Column(name = "item_id", nullable = false) long itemId,

            @Column(name = "problem_id", nullable = false, columnDefinition = "UUID")
            UUID problemId,

            @Column(name = "person", nullable = false, columnDefinition = "TEXT")
            String person,

            @Enumerated(EnumType.STRING) @Column(name = "place", nullable = false, length = 8)
            Place place)
            implements Serializable {}

    @EmbeddedId
    private Id id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    /** The person's account. Null for a tool account that no person has linked. */
    @Column(name = "account_id")
    private @Nullable Long accountId;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 8)
    private Entry.State state;

    /** The saved intent (work) or the token of Hephaestus that took it (private). */
    @Column(name = "held", columnDefinition = "TEXT")
    private @Nullable String held;

    @Column(name = "receipt", columnDefinition = "TEXT")
    private @Nullable String receipt;

    @Column(name = "delivered_at")
    private @Nullable Instant deliveredAt;

    /** The version of the Finding that the session used to explain this problem. */
    @Column(name = "finding_version_id")
    private @Nullable UUID findingVersionId;

    boolean pin(UUID version) {
        if (findingVersionId == null) findingVersionId = version;
        return version.equals(findingVersionId);
    }

    /** The result changed after it was told here: the writer of this place owes the correction in words. */
    @Column(name = "owes", nullable = false)
    private boolean owes;

    @Column(name = "took_back", nullable = false)
    private boolean tookBack;

    /** Nobody could prove whether it was sent. It stays held until a person says it or a receipt arrives. */
    @Column(name = "unsure", nullable = false)
    private boolean unsure;

    /** Closed because the same person is told in the other place. */
    @Column(name = "elsewhere", nullable = false)
    private boolean elsewhere;

    /** Why it is closed, or why the last try did not write it. */
    @Column(name = "reason", columnDefinition = "TEXT")
    private @Nullable String reason;

    /** The kind of reason for which the writer of the place left it out. */
    @Enumerated(EnumType.STRING)
    @Column(name = "because", length = 16)
    private Entry.@Nullable Because because;

    FeedbackDelivery(long workspaceId, long itemId, EntryKey key) {
        this.id = new Id(itemId, key.problem(), key.person(), key.place());
        this.accountId = People.account(key.person());
        this.workspaceId = workspaceId;
        this.state = Entry.State.PLANNED;
    }

    EntryKey key() {
        return new EntryKey(id.problemId(), id.person(), id.place());
    }

    UUID problemId() {
        return id.problemId();
    }

    String person() {
        return id.person();
    }

    Place place() {
        return id.place();
    }

    void close(@Nullable String why) {
        state = Entry.State.CLOSED;
        held = null;
        unsure = false;
        reason = why;
        because = null;
    }

    void leave(String why, Entry.@Nullable Because kind) {
        close(why);
        because = kind;
    }

    void closeElsewhere() {
        close("told on the work");
        elsewhere = true;
    }

    /** The text in the other place never came. */
    void freeAgain(boolean planned, @Nullable String why) {
        elsewhere = false;
        reason = why;
        if (planned) {
            state = Entry.State.PLANNED;
        }
    }

    void plan() {
        findingVersionId = null;
        state = Entry.State.PLANNED;
        held = null;
        unsure = false;
    }

    /** As if nothing was told. */
    void again() {
        plan();
        receipt = null;
        deliveredAt = null;
        tookBack = false;
        owes = false;
        elsewhere = false;
        reason = null;
        because = null;
    }

    void saying(String holder) {
        if (receipt == null) findingVersionId = null;
        state = Entry.State.SAYING;
        held = holder;
        elsewhere = false;
        reason = null;
    }

    void said() {
        state = Entry.State.SAID;
        held = null;
        unsure = false;
    }

    void receipt(String nativeId, Instant at) {
        deliveredAt = at;
        receipt = nativeId;
    }

    void tookBack() {
        tookBack = true;
    }

    void unsure() {
        unsure = true;
    }

    void reason(String why) {
        reason = why;
    }

    void forgetReason() {
        reason = null;
    }

    void owes(boolean next) {
        owes = next;
    }

    Entry entry() {
        return new Entry(key(), state, held, receipt, owes, tookBack, unsure, elsewhere, reason, because);
    }
}
