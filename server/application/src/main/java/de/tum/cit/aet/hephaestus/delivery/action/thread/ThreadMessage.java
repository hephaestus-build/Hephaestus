package de.tum.cit.aet.hephaestus.delivery.action.thread;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** A null observation means unknown. A null wish leaves the thread alone after an unstarted resolve. */
@Entity
@Table(name = "thread_message")
@IdClass(ThreadMessage.Key.class)
@NoArgsConstructor
class ThreadMessage {
    record Key(long workspaceId, UUID id) {}

    @Id
    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Id
    @Column(nullable = false)
    private UUID id;

    @Column(nullable = false)
    int generation;

    @Nullable
    Boolean wanted;

    @Nullable
    Boolean seen;

    @Column(columnDefinition = "TEXT")
    @Nullable
    String actor;

    @Column(length = 16)
    @Nullable
    String provider;

    @Nullable
    Boolean reopens;

    @Column(name = "resolve_written", nullable = false)
    boolean resolveWritten;

    ThreadMessage(long workspaceId, UUID id) {
        this.workspaceId = workspaceId;
        this.id = id;
    }

    boolean resolved() {
        return Boolean.TRUE.equals(wanted);
    }

    boolean pending() {
        return !Objects.equals(wanted, seen);
    }

    boolean current(int asked) {
        return generation == asked && pending();
    }

    void ask(boolean resolve) {
        if (resolved() != resolve) actor = null;
        wanted = resolve;
        seen = null;
        generation++;
    }

    void begin(String tool, boolean mayReopen, String writer) {
        actor = writer;
        provider = tool;
        reopens = mayReopen;
        if (resolved()) resolveWritten = true;
    }

    void confirm() {
        seen = wanted;
        if (!resolved()) resolveWritten = false;
    }
}
