package de.tum.cit.aet.hephaestus.context.commands.declared;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Asked;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Default;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Which declared actions a workspace lets a session propose. A workspace that chose nothing gets the default that the
 * declaration names, so a new action neither disappears nor switches itself on unnoticed.
 */
@Service
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class ActionSettings {
    private final DeclaredActionCatalog catalog;
    private final ActionSettingRows rows;
    private final AuditLog audit;
    private final OwnerScope owners;

    /**
     * One action in the settings of a workspace.
     *
     * @param toolName the name of the tool for people; null when this release does not declare the action
     * @param chosen what the workspace chose; null when it chose nothing
     * @param byDefault what holds without a choice; null when this release does not declare the action
     * @param enabled whether a session can propose the action now. An action that is not declared is never enabled
     * @param nativeName how the tool names the action; null when this release does not declare it
     * @param words what the action does; null when this release does not declare it
     */
    public record Setting(
            String tool,
            String action,
            @Nullable String toolName,
            @Nullable Boolean chosen,
            @Nullable Boolean byDefault,
            boolean enabled,
            @Nullable String nativeName,
            @Nullable String words) {
        /** Whether this release declares the action. A setting of an action that it does not can only be removed. */
        public boolean declared() {
            return byDefault != null;
        }
    }

    /** Whether a session of the workspace can propose the action. Only the server asks for the other actions. */
    @Transactional(readOnly = true)
    public boolean enabled(long workspaceId, IntegrationKind tool, ActionDeclaration declaration) {
        if (!(declaration.asked() instanceof Asked.BySession session)) return false;
        return rows.chosen(workspaceId, tool.name(), declaration.name().value())
                .orElse(session.byDefault() == Default.ON);
    }

    /**
     * Every action that a session can be offered in a tool, with what the workspace chose, and each choice of the
     * workspace for an action that this release no longer declares.
     */
    @Transactional(readOnly = true)
    public List<Setting> list(long workspaceId) {
        owners.ofWorkspaceJob(workspaceId);
        Map<String, Boolean> chosen = new HashMap<>();
        for (var row : rows.chosen(workspaceId)) chosen.put(row.tool() + " " + row.action(), row.enabled());
        List<Setting> settings = new ArrayList<>();
        for (var declared : catalog.all()) {
            if (!(declared.declaration().asked() instanceof Asked.BySession session)) continue;
            String tool = declared.tool().name();
            String action = declared.name().value();
            Boolean choice = chosen.remove(tool + " " + action);
            boolean byDefault = session.byDefault() == Default.ON;
            settings.add(new Setting(
                    tool,
                    action,
                    declared.tool().displayName(),
                    choice,
                    byDefault,
                    choice == null ? byDefault : choice,
                    declared.declaration().nativeName(),
                    declared.declaration().words()));
        }
        for (var row : rows.chosen(workspaceId)) {
            if (chosen.containsKey(row.tool() + " " + row.action()))
                settings.add(new Setting(row.tool(), row.action(), null, row.enabled(), null, false, null, null));
        }
        return settings;
    }

    /**
     * What the audit log keeps of a choice.
     *
     * @param chosen whether the workspace chose it; otherwise it is the default of the declaration
     * @param enabled null when nothing was chosen and this release does not declare the action
     */
    record ChoiceSnapshot(
            String tool,
            String action,
            boolean chosen,
            @Nullable Boolean enabled) implements ConfigAuditSnapshot {}

    /**
     * Switches an action on or off for the workspace.
     *
     * @throws EntityNotFoundException when no session can propose the action in this release
     */
    @Transactional
    public void choose(long workspaceId, String tool, String action, boolean enabled) {
        if (byDefault(tool, action).isEmpty()) throw new EntityNotFoundException("Action", tool + " " + action);
        owners.ofWorkspaceJob(workspaceId);
        var before = snapshot(workspaceId, tool, action);
        rows.choose(workspaceId, tool, action, enabled);
        record(workspaceId, before);
    }

    /**
     * Removes the choice of the workspace, so that the default of the declaration holds again. It also removes the
     * choice for an action that this release no longer declares.
     *
     * @return whether the workspace had chosen
     */
    @Transactional
    public boolean reset(long workspaceId, String tool, String action) {
        owners.ofWorkspaceJob(workspaceId);
        var before = snapshot(workspaceId, tool, action);
        if (rows.reset(workspaceId, tool, action) == 0) return false;
        record(workspaceId, before);
        return true;
    }

    /** The default of an action that a session can propose. Empty for every other name. */
    private Optional<Boolean> byDefault(String tool, String action) {
        return catalog.find(tool, action)
                .map(declared -> declared.declaration().asked())
                .filter(Asked.BySession.class::isInstance)
                .map(asked -> ((Asked.BySession) asked).byDefault() == Default.ON);
    }

    private ChoiceSnapshot snapshot(long workspaceId, String tool, String action) {
        Optional<Boolean> chosen = rows.chosen(workspaceId, tool, action);
        return new ChoiceSnapshot(
                tool,
                action,
                chosen.isPresent(),
                chosen.or(() -> byDefault(tool, action)).orElse(null));
    }

    private void record(long workspaceId, ChoiceSnapshot before) {
        audit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.WORKSPACE_FEATURES,
                workspaceId,
                workspaceId,
                before,
                snapshot(workspaceId, before.tool(), before.action())));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void eraseWorkspace(long workspaceId) {
        owners.ofWorkspaceJob(workspaceId);
        rows.eraseWorkspace(workspaceId);
    }
}
