package de.tum.cit.aet.hephaestus.mentoring.conversations.settings;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionTools;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.ConnectionConversationsDTO.ConnectionSwitchDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads and changes the switches of a workspace and of its connections. A change waits for each send that read the
 * switches and did not yet record its start. After the change, no message leaves that the switch does not allow.
 */
@Service
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MentoringSettingsService {
    private final MentoringSwitchRepository switches;
    private final ConnectionTools connections;
    private final List<Integration<?, ?, ?, ?>> integrations;
    private final WorkspaceQueries workspaces;
    private final OwnerScope owners;
    private final AuditLog audit;

    /** @param connectionId null for the switches of the workspace */
    record Snapshot(@Nullable Long connectionId, boolean sharedConversations, boolean privateConversations)
            implements ConfigAuditSnapshot {
        static Snapshot workspace(MentoringSwitches read) {
            return new Snapshot(null, read.workspaceShared(), read.workspacePrivate());
        }

        static Snapshot connection(long id, MentoringSwitches read) {
            return new Snapshot(
                    id, Boolean.TRUE.equals(read.connectionShared()), Boolean.TRUE.equals(read.connectionPrivate()));
        }
    }

    public MentoringSettingsDTO get(WorkspaceContext workspace) {
        return MentoringSettingsDTO.of(read(workspace, null));
    }

    @Transactional
    public MentoringSettingsDTO update(WorkspaceContext workspace, UpdateConversationsRequestDTO change) {
        lock(workspace);
        var before = read(workspace, null);
        for (var which : Conversations.values()) {
            var enabled = change.of(which);
            if (enabled != null) switches.changeWorkspace(workspace.id(), which, enabled);
        }
        var after = read(workspace, null);
        record(workspace, Snapshot.workspace(before), Snapshot.workspace(after));
        return MentoringSettingsDTO.of(after);
    }

    public ConnectionConversationsDTO getConnection(WorkspaceContext workspace, long connectionId) {
        return of(read(workspace, connectionId), supported(workspace, connectionId));
    }

    @Transactional
    public ConnectionConversationsDTO updateConnection(
            WorkspaceContext workspace, long connectionId, UpdateConversationsRequestDTO change) {
        lock(workspace);
        var supported = supported(workspace, connectionId);
        var before = read(workspace, connectionId);
        for (var which : Conversations.values()) {
            var enabled = change.of(which);
            if (enabled == null) continue;
            if (!supported.contains(which))
                throw new InvalidInputException("This connection does not support these conversations.");
            switches.changeConnection(
                    workspace.id(), connectionId, which, Boolean.TRUE.equals(before.connection(which)), enabled);
        }
        var after = read(workspace, connectionId);
        record(workspace, Snapshot.connection(connectionId, before), Snapshot.connection(connectionId, after));
        return of(after, supported);
    }

    /** The workspace comes before the switches, the order in which a send takes them. */
    private void lock(WorkspaceContext workspace) {
        var _ = workspaces
                .findByIdForUpdate(workspace.id())
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspace.slug()));
        switches.lock();
        owners.ofWorkspaceJob(workspace.id());
    }

    private MentoringSwitches read(WorkspaceContext workspace, @Nullable Long connectionId) {
        return switches.read(workspace.id(), connectionId)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspace.slug()));
    }

    private void record(WorkspaceContext workspace, Snapshot before, Snapshot after) {
        if (before.equals(after)) return;
        audit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.MENTORING_SETTINGS, workspace.id(), workspace.id(), before, after));
    }

    /** What the tool of the connection can do decides which conversations it has. */
    private Set<Conversations> supported(WorkspaceContext workspace, long connectionId) {
        var tool = connections
                .find(workspace.id(), connectionId)
                .orElseThrow(() -> new EntityNotFoundException("Connection", connectionId));
        var supported = EnumSet.noneOf(Conversations.class);
        integrations.stream()
                .filter(integration -> integration.provider().equals(tool))
                .flatMap(integration -> integration.actions().stream())
                .map(Integration.Act::operation)
                .forEach(operation -> {
                    if (operation == Operation.DIRECT_MESSAGE) supported.add(Conversations.PRIVATE);
                    if (operation == Operation.COMMENT || operation == Operation.REPLY)
                        supported.add(Conversations.SHARED);
                });
        return supported;
    }

    private static ConnectionConversationsDTO of(MentoringSwitches read, Set<Conversations> supported) {
        return new ConnectionConversationsDTO(
                supported.contains(Conversations.SHARED) ? connectionSwitch(read, Conversations.SHARED) : null,
                supported.contains(Conversations.PRIVATE) ? connectionSwitch(read, Conversations.PRIVATE) : null);
    }

    private static ConnectionSwitchDTO connectionSwitch(MentoringSwitches read, Conversations which) {
        return new ConnectionSwitchDTO(
                Boolean.TRUE.equals(read.connection(which)),
                read.offAboveConnection(which).orElse(null));
    }
}
