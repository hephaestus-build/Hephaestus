package de.tum.cit.aet.hephaestus.context.commands.declared;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.NoArgsConstructor;

/**
 * What one workspace chose for one declared action of one tool. A workspace that chose nothing has no row, and the
 * default of the declaration holds. The tool and the action are stored as text, so a row stays listed, and can be
 * removed, when a later release no longer declares its action.
 */
@Entity
@Table(name = "workspace_action_setting")
@IdClass(ActionSetting.Key.class)
@NoArgsConstructor
class ActionSetting {
    record Key(long workspaceId, String tool, String action) {}

    @Id
    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Id
    @Column(nullable = false, length = 16)
    private String tool;

    @Id
    @Column(nullable = false, length = ActionName.MAX_LENGTH)
    private String action;

    @Column(nullable = false)
    boolean enabled;

    @Column(name = "changed_at", nullable = false)
    Instant changedAt;
}
