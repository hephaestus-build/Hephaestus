package de.tum.cit.aet.hephaestus.reviews.review;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** A deadline and the event that can reach it first. Live work has no evaluation run. */
@Entity
@Table(
        name = "agreed_moment",
        uniqueConstraints = {
            @UniqueConstraint(columnNames = {"workspace_id", "id"}),
            @UniqueConstraint(columnNames = {"workspace_id", "workflow_id", "step"})
        },
        indexes = {
            @Index(columnList = "workspace_id,run_id,due_at"),
            @Index(columnList = "workspace_id,connection_id,item_id")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@NamedInterface(name = "review", propagate = false)
public class AgreedMoment {
    @Id
    private UUID id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "run_id")
    private @Nullable UUID runId;

    @Column(nullable = false)
    private String destination;

    @Column(name = "cause_id", nullable = false, columnDefinition = "text")
    private String cause;

    @Column(name = "due_at", nullable = false)
    private Instant dueAt;

    @Column(name = "item_id")
    private @Nullable Long itemId;

    @Column(name = "connection_id")
    private @Nullable Long connectionId;

    @Column(name = "account_id")
    private @Nullable Long accountId;

    public static AgreedMoment session(
            long workspace,
            long connection,
            long item,
            @Nullable Long person,
            UUID instruction,
            String cause,
            Instant due,
            @Nullable String event) {
        var row = new AgreedMoment(workspace, null, event == null ? "follow-up" : "automation", cause, due);
        row.itemId = item;
        row.connectionId = connection;
        row.accountId = person;
        row.step = instruction.toString();
        row.selector = event;
        return row;
    }

    @Column(name = "workflow_id")
    private @Nullable UUID workflowId;

    private @Nullable String step;
    private @Nullable String selector;

    @Column(name = "reached_by")
    private @Nullable String reachedBy;

    @Column(nullable = false)
    private boolean delivered;

    public AgreedMoment(long workspace, @Nullable UUID run, String destination, String cause, Instant due) {
        this.id = UUID.randomUUID();
        this.workspaceId = workspace;
        this.runId = run;
        this.destination = destination;
        this.cause = cause;
        this.dueAt = due;
    }

    public void move(String source, Instant due) {
        this.cause = source;
        this.dueAt = due;
    }

    public static AgreedMoment workflow(
            long workspace,
            @Nullable UUID run,
            UUID workflow,
            long item,
            @Nullable Long connection,
            String step,
            String selector,
            String cause,
            Instant due) {
        var moment = new AgreedMoment(workspace, run, "workflow", cause, due);
        moment.workflowId = workflow;
        moment.itemId = item;
        moment.connectionId = connection;
        moment.step = step;
        moment.selector = selector;
        return moment;
    }

    /** The caller holds the workflow lock. A retry of the winner receives the same answer. */
    public boolean observe(String key, String event, Instant at, Instant now) {
        if (reachedBy != null) return reachedBy.equals(key);
        if (at.isAfter(dueAt) || now.isAfter(dueAt) || (!event.equals("revision") && !event.equals(selector)))
            return false;
        reachedBy = key;
        return true;
    }

    public boolean timeout(Instant now) {
        if (dueAt.isAfter(now) || delivered || (reachedBy != null && !"timeout".equals(reachedBy))) return false;
        reachedBy = "timeout";
        return true;
    }

    public void acknowledge() {
        delivered = true;
    }
}
