package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks.RepositorySourceLocks;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.SelectedProjectMembers;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.actors.GitLabUserService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.graphql.GitLabGroupMemberResponse;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GitLabSelectionSnapshots.Capture;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GitLabSelectionSnapshots.Monitored;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GitLabSelectionSnapshots.Snapshot;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectMemberSync;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectMemberSync.ListedMember;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectMemberSync.ProjectMembers;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderMembers;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderSync;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderSyncLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sets the members of a workspace that follows only the GitLab projects it selected. A person is a member while a
 * selected project grants them access itself ({@link #PROJECT_GRANT_RELATIONS}), or while a group strictly between
 * the connected group and a selected project does ({@link GitLabGroupMemberResponse#OWN_RELATIONS}). A grant of the
 * connected group or of one of its ancestors alone selects no project. Only the connected group can report an administrator.
 *
 * <p>The workspace, its connection and its monitors are read first. GitLab is then asked with the workspace's own
 * credential, outside a transaction. Members change only after every listing is complete, in one short transaction
 * under the connection's lifecycle lock, and only while nothing read first has changed: Stop, Add and a selection
 * change take the same lock. Anything less changes nobody.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabSelectedMembershipProjection implements SelectedProjectMembers {

    private static final Logger log = LoggerFactory.getLogger(GitLabSelectedMembershipProjection.class);

    /** A project's own grants: its members and the members of groups invited to it, not what it inherits. */
    private static final List<String> PROJECT_GRANT_RELATIONS = List.of("DIRECT", "INVITED_GROUPS");

    /** A guest grant on a project does not read its code, as for the members that a project gives the workspace. */
    private static final int REPORTER_ACCESS_LEVEL = 20;

    public enum Outcome {
        /** The workspace follows every project of its group, or has no active GitLab connection: nothing changed. */
        NOT_SELECTED,
        /** The workspace's members are what the selected projects and their subgroups grant now. */
        APPLIED,
        /** GitLab or a monitor did not say who is granted access: nothing changed. */
        UNKNOWN,
        /** The connection, the selection or a monitor changed while GitLab was read: nothing changed. */
        STALE
    }

    private final GroupMemberRepository groupMembers;
    private final ProjectMemberSync projectMembers;
    private final GroupReads groups;
    private final GitLabUserService userService;
    private final RepositorySourceLocks locks;
    private final ProviderSyncLocks syncLocks;
    private final TransactionTemplate transactionTemplate;
    private final GitLabSelectionSnapshots snapshots;

    public GitLabSelectedMembershipProjection(
            GroupMemberRepository groupMembers,
            ProjectMemberSync projectMembers,
            GroupReads groups,
            GitLabUserService userService,
            RepositorySourceLocks locks,
            ProviderSyncLocks syncLocks,
            TransactionTemplate transactionTemplate,
            GitLabSelectionSnapshots snapshots) {
        this.groupMembers = groupMembers;
        this.projectMembers = projectMembers;
        this.groups = groups;
        this.userService = userService;
        this.locks = locks;
        this.syncLocks = syncLocks;
        this.transactionTemplate = transactionTemplate;
        this.snapshots = snapshots;
    }

    /**
     * Sets the members of {@code workspaceId} when it follows only its selected GitLab projects.
     *
     * @return what changed; only {@link Outcome#APPLIED} changed a membership
     */
    public Outcome project(long workspaceId) {
        Capture capture =
                Objects.requireNonNull(transactionTemplate.execute(status -> snapshots.capture(workspaceId, true)));
        Snapshot snapshot = capture.snapshot();
        return snapshot == null ? capture.outcome() : readAndApply(snapshot);
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    /** The people whom {@link #project} would let join. Also empty when a monitor does not say who has access. */
    @Override
    public Optional<List<PersonIdentity>> listed(long workspaceId) {
        Snapshot snapshot = Objects.requireNonNull(
                        transactionTemplate.execute(status -> snapshots.capture(workspaceId, false)))
                .snapshot();
        if (snapshot == null) return Optional.empty();
        return tryReadGrants(snapshot)
                .map(granted -> granted.stream()
                        .flatMap(person -> userService.identity(person, snapshot.serverId()).stream())
                        .toList());
    }

    private Optional<Collection<GitLabUserLookup>> tryReadGrants(Snapshot snapshot) {
        try {
            return readGrants(snapshot);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            log.warn("Failed selected membership read: workspaceId={}", snapshot.workspaceId(), e);
        }
        return Optional.empty();
    }

    private Outcome readAndApply(Snapshot snapshot) {
        long workspaceId = snapshot.workspaceId();
        Optional<Collection<GitLabUserLookup>> granted = tryReadGrants(snapshot);
        if (granted.isEmpty()) {
            log.warn("Skipped selected membership changes: reason=incompleteListing, workspaceId={}", workspaceId);
            return Outcome.UNKNOWN;
        }
        Collection<GitLabUserLookup> people = granted.get();
        return Objects.requireNonNullElse(
                transactionTemplate.execute(status -> apply(snapshot, people)), Outcome.UNKNOWN);
    }

    /**
     * Everyone a selected project or a group between the connected group and a selected project grants access
     * itself, each once; empty when one listing is incomplete or answers for another project or subgroup.
     */
    private Optional<Collection<GitLabUserLookup>> readGrants(Snapshot snapshot) throws InterruptedException {
        Map<String, GitLabUserLookup> granted = new LinkedHashMap<>();
        // Each subgroup with one selected project below it, which GitLab names again with the members.
        Map<String, Monitored> subgroups = new TreeMap<>();
        for (Monitored project : snapshot.monitors().values()) {
            Optional<ProjectMembers> listing =
                    projectMembers.listProjectMembers(snapshot.workspaceId(), project.path(), PROJECT_GRANT_RELATIONS);
            // Only the project the monitor names by id answers for it; a project now at its path lends nothing.
            if (listing.isEmpty() || !Objects.equals(listing.get().projectNativeId(), project.nativeId())) {
                return Optional.empty();
            }
            for (ListedMember member : listing.get().members()) {
                if (member.accessLevel() >= REPORTER_ACCESS_LEVEL) {
                    granted.putIfAbsent(member.globalId(), member.lookup());
                }
            }
            for (String subgroup : groupsBetween(snapshot.group(), project.path())) {
                subgroups.putIfAbsent(subgroup, project);
            }
        }
        for (var subgroup : subgroups.entrySet()) {
            Monitored project = subgroup.getValue();
            Optional<List<GitLabUserLookup>> members = groups.listOwnGroupMembers(
                    snapshot.workspaceId(), subgroup.getKey(), project.path(), project.nativeId());
            if (members.isEmpty()) {
                return Optional.empty();
            }
            for (GitLabUserLookup member : members.get()) {
                granted.putIfAbsent(Objects.requireNonNull(member.globalId()), member);
            }
        }
        return Optional.of(List.copyOf(granted.values()));
    }

    /** Every group strictly between the connected group and the project at {@code path}, outermost first. */
    private static List<String> groupsBetween(String group, String path) {
        List<String> between = new ArrayList<>();
        for (int end = path.indexOf('/', group.length() + 1); end > 0; end = path.indexOf('/', end + 1)) {
            between.add(path.substring(0, end));
        }
        return between;
    }

    private Outcome apply(Snapshot snapshot, Collection<GitLabUserLookup> granted) {
        long workspaceId = snapshot.workspaceId();
        List<PersonIdentity> people = granted.stream()
                .flatMap(person -> userService.identity(person, snapshot.serverId()).stream())
                .toList();
        ProviderSync sync = syncLocks.lock(workspaceId, people).orElse(null);
        if (sync == null) {
            return Outcome.STALE;
        }
        if (!snapshots.unchanged(snapshot)) {
            log.info("Skipped selected membership changes: reason=changedWhileRead, workspaceId={}", workspaceId);
            return Outcome.STALE;
        }
        Long groupId = snapshot.groupId();
        Set<Long> administrators = groupId == null ? Set.of() : groupMembers.findAdministrators(groupId);
        Map<Long, ProviderMembers.Role> desired = new HashMap<>();
        for (GitLabUserLookup person : granted) {
            // Omit erased people from the listing (#6185).
            if (userService.isErased(person, snapshot.serverId())) continue;
            ProviderUser user = userService.findOrCreateUser(person, snapshot.serverId());
            // An erasure admitted after the first check leaves no mirror row to store: still an erased person.
            if (user == null && userService.isErased(person, snapshot.serverId())) continue;
            if (user == null) {
                // The listing is incomplete without this person. The other mirror rows stored so far stay.
                log.warn("Skipped selected membership changes: reason=userNotResolved, workspaceId={}", workspaceId);
                return Outcome.UNKNOWN;
            }
            // A project or subgroup grant administers nothing here; only the connected group does.
            desired.put(
                    user.getId(),
                    administrators.contains(user.getId()) ? ProviderMembers.Role.ADMIN : ProviderMembers.Role.MEMBER);
        }
        locks.applyRoster(sync, snapshot.grant(), new ProviderMembers.Complete(desired));
        log.info("Synced selected workspace members: workspaceId={}, memberCount={}", workspaceId, desired.size());
        return Outcome.APPLIED;
    }
}
