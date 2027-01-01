package de.tum.cit.aet.hephaestus.context.commands.declared;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * One action that a session proposed, from its proposal on. The outbox row of the action keeps no payload after its
 * end, so this row holds what a later edit, removal or undo needs: where the action is and how the tool names what it
 * wrote. It holds no text and no person. The tool and the name are stored as text, so a row stays readable when a later
 * release no longer declares its action.
 */
@Entity
@Table(name = "tool_action")
@IdClass(ToolAction.Key.class)
@NoArgsConstructor
class ToolAction {
    record Key(long workspaceId, String key) {}

    @Id
    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Id
    @Column(name = "action_key", nullable = false, length = DeclaredActions.MAX_KEY_LENGTH)
    private String key;

    @Column(nullable = false, length = 16)
    String tool;

    @Column(nullable = false, length = ActionName.MAX_LENGTH)
    String name;

    @Column(name = "connection_id", nullable = false)
    long connectionId;

    @Column(name = "item_kind", nullable = false, length = 64)
    String itemKind;

    @Column(nullable = false, length = DeclaredActions.MAX_ITEM_LENGTH)
    String item;

    /** The key of the earlier action that this one edits, removes or undoes. */
    @Column(name = "target_key", length = DeclaredActions.MAX_KEY_LENGTH)
    @Nullable
    String targetKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    ActionOutcome outcome;

    @Column(name = "native_id", columnDefinition = "TEXT")
    @Nullable
    String nativeId;

    @Column(columnDefinition = "TEXT")
    @Nullable
    String reason;

    @Column(name = "created_at", nullable = false)
    Instant createdAt;

    @Column(name = "ended_at")
    @Nullable
    Instant endedAt;

    ToolAction(
            long workspaceId,
            String key,
            String tool,
            String name,
            long connectionId,
            String itemKind,
            String item,
            @Nullable String targetKey,
            Instant now) {
        this.workspaceId = workspaceId;
        this.key = key;
        this.tool = tool;
        this.name = name;
        this.connectionId = connectionId;
        this.itemKind = itemKind;
        this.item = item;
        this.targetKey = targetKey;
        this.outcome = ActionOutcome.PENDING;
        this.createdAt = now;
    }

    String key() {
        return key;
    }

    /** Whether the row names the same action on the same work. A second proposal under one key must. */
    boolean sameAs(String tool, String name, long connectionId, String itemKind, String item) {
        return this.tool.equals(tool)
                && this.name.equals(name)
                && this.connectionId == connectionId
                && this.itemKind.equals(itemKind)
                && this.item.equals(item);
    }

    void end(ActionOutcome outcome, @Nullable String nativeId, @Nullable String reason, Instant now) {
        this.outcome = outcome;
        if (nativeId != null) this.nativeId = nativeId;
        if (reason != null) this.reason = reason;
        this.endedAt = now;
    }
}
