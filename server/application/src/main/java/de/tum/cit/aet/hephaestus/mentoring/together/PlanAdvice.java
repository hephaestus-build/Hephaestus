package de.tum.cit.aet.hephaestus.mentoring.together;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.io.Serializable;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** What a person's Mentor adds to the plan after a review. A newer word of the same Mentor replaces it. */
@Entity
@Table(
        name = "feedback_plan_advice",
        indexes = @Index(name = "idx_feedback_plan_advice_account", columnList = "account_id"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class PlanAdvice {
    @Embeddable
    record Id(
            @Column(name = "item_id", nullable = false) long itemId,
            @Column(name = "account_id", nullable = false) long person)
            implements Serializable {}

    @EmbeddedId
    private Id id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, length = 8)
    private Advice.Kind kind;

    @Column(name = "text", columnDefinition = "TEXT")
    private @Nullable String text;

    /** Until when the advice holds, in the Mentor's words. */
    @Column(name = "until", columnDefinition = "TEXT")
    private @Nullable String until;

    @Column(name = "n", nullable = false)
    private long n;

    PlanAdvice(long workspaceId, long itemId, long person) {
        this.id = new Id(itemId, person);
        this.workspaceId = workspaceId;
        this.kind = Advice.Kind.NOTHING;
    }

    long person() {
        return id.person();
    }

    void replace(Advice.Kind nextKind, @Nullable String nextText, @Nullable String nextUntil, long atNumber) {
        kind = nextKind;
        text = nextText;
        until = nextUntil;
        n = atNumber;
    }

    /** Advice without its words says nothing. */
    void forgetWords() {
        kind = Advice.Kind.NOTHING;
        text = null;
        until = null;
    }

    Advice advice() {
        return new Advice(id.person(), kind, text, until, n);
    }
}
