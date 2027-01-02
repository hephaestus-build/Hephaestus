package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/**
 * What the plan last learned about one problem of the item. Reviews owns the problem. This row is the state on which
 * the plan's entries were last decided, so a step on the plan needs no read outside the item's lock.
 */
@Entity
@Table(name = "feedback_plan_problem")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class PlanProblem {
    @Embeddable
    record Id(
            @Column(name = "item_id", nullable = false) long itemId,

            @Column(name = "problem_id", nullable = false, columnDefinition = "UUID")
            UUID problemId)
            implements Serializable {}

    @EmbeddedId
    private Id id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 16)
    private Problem.State state;

    @Column(name = "version", nullable = false)
    private int version;

    @Column(name = "revision", nullable = false, columnDefinition = "TEXT")
    private String revision;

    /** About a person's own reviews or comments: for this person only, so it has no entry on the work. */
    @Column(name = "personal", nullable = false)
    private boolean personal;

    /** Severity MAJOR or CRITICAL. */
    @Column(name = "serious", nullable = false)
    private boolean serious;

    /** Where it is, as the newest review saw it: one {@link Where#text()} each. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "places", nullable = false, columnDefinition = "text[]")
    private String[] places = new String[0];

    /** The code names in the statement of the newest review. A name can be a login ({@link ErasedPlanWords}). */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "names", nullable = false, columnDefinition = "text[]")
    private String[] names = new String[0];

    PlanProblem(long workspaceId, long itemId, UUID problemId, String revision, boolean personal, boolean serious) {
        this.id = new Id(itemId, problemId);
        this.workspaceId = workspaceId;
        this.state = Problem.State.OPEN;
        this.version = 1;
        this.revision = revision;
        this.personal = personal;
        this.serious = serious;
    }

    UUID problemId() {
        return id.problemId();
    }

    void changed(Problem.State next) {
        state = next;
        version += 1;
    }

    void changed(Problem.State next, String atRevision) {
        changed(next);
        revision = atRevision;
    }

    /** A push moves lines, so the newest review says where a problem is. Null keeps what is known. */
    void located(@Nullable List<Where> where, @Nullable List<String> named) {
        if (where != null) {
            places = where.stream().map(Where::text).toArray(String[]::new);
        }
        if (named != null) {
            names = named.toArray(String[]::new);
        }
    }

    Problem problem() {
        return new Problem(
                id.problemId(),
                state,
                version,
                revision,
                personal,
                serious,
                Arrays.stream(places).map(Where::parse).toList(),
                List.of(names));
    }
}
