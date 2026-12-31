package de.tum.cit.aet.hephaestus.work.scm.workspace.place;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmManifest;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.workspace.ScmMemberRepository;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceMirror;
import de.tum.cit.aet.hephaestus.work.scm.workspace.settings.WorkspaceTeamSettingsService;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepository;
import de.tum.cit.aet.hephaestus.work.spi.PlaceReader;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitor;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.workspaces.authorization.WorkspaceAccessService;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Organizations, groups, teams and repositories of the source-control tools. The manifest names each kind. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class ScmPlaces implements PlaceReader {
    static final String ROOT = "root";
    static final String TEAM = "team";
    public static final String ACCOUNT = "account";
    private static final String REPOSITORY = "repository";

    private final WorkspaceMirror mirror;
    private final ScmReferences references;
    private final RepositoryReadAccess access;
    private final RepositoryMonitors monitors;
    private final TeamRepository teams;
    private final WorkspaceTeamSettingsService settings;
    private final WorkspaceAccessService authorization;
    private final ScmMemberRepository members;
    private final ScmPlaceRepository places;
    private final List<ScmManifest> manifests;

    @Override
    public Set<IntegrationKind> kinds() {
        return manifests.stream().map(ScmManifest::kind).collect(Collectors.toSet());
    }

    /** One place while its connections and the work below it are collected. */
    private static final class Node {
        private final ScmReferences.Source source;
        private final String key;
        private final String kind;
        private final String referenceKind;
        private final String id;
        private final @Nullable String title;
        private final String path;
        private final @Nullable String url;
        private final Set<ProviderReference.Origin> connections = new LinkedHashSet<>();
        private final List<Coverage> coverage = new ArrayList<>();
        private @Nullable String parent;
        private @Nullable String avatarUrl;
        private boolean mine;
        private boolean shown;

        private Node(
                ScmReferences.Source source,
                String key,
                String kind,
                String referenceKind,
                String id,
                @Nullable String title,
                String path,
                @Nullable String url) {
            this.source = source;
            this.key = key;
            this.kind = kind;
            this.referenceKind = referenceKind;
            this.id = id;
            this.title = title;
            this.path = path;
            this.url = url;
        }
    }

    @Override
    public List<Place> places(long workspaceId, long accountId) {
        boolean admin = authorization.isAdminWithoutElevation();
        var page = references.page(workspaceId);
        var mine = places.placesOf(workspaceId, accountId);
        var myRoots = ids(mine, true);
        var myTeams = ids(mine, false);
        var nodes = new LinkedHashMap<String, Node>();
        // A path is unique on its server only, so each lookup by path stays within one provider.
        var byPath = new HashMap<Long, Map<String, Node>>();

        for (var root : mirror.roots(workspaceId)) {
            var organization = root.organization();
            long providerId = organization.getProviderId();
            var source = Objects.requireNonNull(root.page().sources().get(providerId));
            var manifest = source.manifest();
            var login = organization.getLogin();
            var paths = byPath.computeIfAbsent(providerId, ignored -> new HashMap<>());
            Node top = null;
            if (authorization.isAdmin()
                    || !manifest.rootIsTeam()
                    || !teams.isHiddenRoot(workspaceId, organization.getId(), providerId, organization.getNativeId())) {
                top = nodes.computeIfAbsent(
                        PlaceReader.key(source.kind(), ROOT, organization.getId()),
                        key -> new Node(
                                source,
                                key,
                                manifest.rootPlace(login),
                                manifest.rootReferenceKind(),
                                organization.getNativeId().toString(),
                                organization.getName(),
                                login,
                                source.pageUrl(login)));
                top.connections.add(source.origin());
                top.avatarUrl = organization.getAvatarUrl();
                top.mine |= myRoots.contains(organization.getId());
                paths.put(path(login), top);
            }
            addTeams(workspaceId, root, source, top, myTeams, nodes, paths);
        }
        addRepositories(workspaceId, accountId, page, nodes, byPath);

        for (var node : List.copyOf(nodes.values())) {
            if (!node.shown && !node.mine && !admin) continue;
            var seen = new HashSet<String>();
            for (Node at = node; at != null && seen.add(at.key); at = at.parent == null ? null : nodes.get(at.parent)) {
                at.shown = true;
                if (at != node
                        && node.kind.equals(node.source.manifest().placeCodes().repository()))
                    at.coverage.addAll(node.coverage);
            }
        }
        return nodes.values().stream()
                .filter(node -> node.shown)
                .map(node -> place(node, admin, nodes))
                .toList();
    }

    private void addTeams(
            long workspaceId,
            WorkspaceMirror.ConnectedRoot root,
            ScmReferences.Source source,
            @Nullable Node top,
            Set<Long> mine,
            Map<String, Node> nodes,
            Map<String, Node> paths) {
        var organization = root.organization();
        var manifest = source.manifest();
        // An admin can show a hidden team again. A secret team is only for whom the tool shows it to.
        var excluded = authorization.isAdmin()
                ? settings.getSecretTeamIds(workspaceId, organization.getId())
                : settings.getExcludedTeamIds(workspaceId, organization.getId(), true);
        var found = teams.findAllByOrganizationIdAndProviderId(organization.getId(), organization.getProviderId());
        // GitLab keeps the connected group as a team too. Its place is the root.
        var twin = found.stream()
                .filter(team -> team.getNativeId().equals(organization.getNativeId()))
                .map(Team::getId)
                .collect(Collectors.toSet());
        var visible = found.stream()
                .filter(team -> !twin.contains(team.getId()) && !excluded.contains(team.getId()))
                .collect(Collectors.toMap(Team::getId, Function.identity()));
        for (var team : visible.values()) {
            var page = manifest.teamPage(organization.getLogin(), team.getSlug());
            var node = nodes.computeIfAbsent(
                    PlaceReader.key(source.kind(), TEAM, team.getId()),
                    key -> new Node(
                            source,
                            key,
                            manifest.placeCodes().team(),
                            "scm.team",
                            team.getId().toString(),
                            team.getName(),
                            page.path(),
                            source.pageUrl(page.address())));
            node.connections.add(source.origin());
            node.mine |= mine.contains(team.getId());
            var parent = team.getParentId();
            if (parent == null || twin.contains(parent)) node.parent = top == null ? null : top.key;
            else if (visible.containsKey(parent)) node.parent = PlaceReader.key(source.kind(), TEAM, parent);
            if (manifest.rootIsTeam()) paths.put(path(page.path()), node);
        }
    }

    private void addRepositories(
            long workspaceId,
            long accountId,
            ScmReferences.Page page,
            Map<String, Node> nodes,
            Map<Long, Map<String, Node>> byPath) {
        var readable = access.features(workspaceId, accountId);
        if (readable.isEmpty()) return;
        var states = monitors.ofWorkspace(workspaceId).stream()
                .collect(Collectors.toMap(RepositoryMonitor::id, Function.identity()));
        monitors.repositories(workspaceId).stream()
                .filter(row -> readable.containsKey(new RepositoryReadAccess.Source(row.connectionId(), row.id())))
                .sorted(Comparator.comparing(MonitoredRepository::path)
                        .thenComparingLong(MonitoredRepository::monitorId))
                .forEach(row -> {
                    var source = page.onConnection(row.connectionId()).sources().get(row.providerId());
                    if (source == null) return;
                    var full = row.path();
                    var node = nodes.computeIfAbsent(
                            PlaceReader.key(source.kind(), REPOSITORY, row.id()),
                            key -> new Node(
                                    source,
                                    key,
                                    source.manifest().placeCodes().repository(),
                                    ScmItemEvents.REPOSITORY.value(),
                                    Long.toString(row.id()),
                                    full.substring(full.lastIndexOf('/') + 1),
                                    full,
                                    source.pageUrl(full)));
                    node.connections.add(source.origin());
                    node.shown = true;
                    node.coverage.add(coverage(states.get(row.monitorId())));
                    var parent = byPath.getOrDefault(row.providerId(), Map.of())
                            .get(path(full.substring(0, Math.max(0, full.lastIndexOf('/')))));
                    node.parent = parent == null ? null : parent.key;
                });
    }

    /**
     * The id of a group in the addresses and filters of its tool. A connected group and a subgroup are rows of two
     * tables, so the same number can stand for one of each.
     */
    public static String groupId(String key) {
        var stored = key.substring(key.lastIndexOf('.') + 1);
        return key.contains("." + TEAM + ".") ? "subgroup-" + stored : stored;
    }

    /**
     * The repositories in these groups and in all that is inside them, as far as this reader sees the groups and may
     * read the repositories. A tool of organizations and teams has no groups.
     *
     * @param ids each as {@link #groupId} gives it
     */
    public Set<Long> repositoriesInGroups(long workspaceId, long accountId, Set<String> ids) {
        var seen = places(workspaceId, accountId);
        var found = new HashSet<Long>();
        for (var manifest : manifests) {
            if (!manifest.rootIsTeam()) continue;
            var tool = manifest.kind().path() + ".";
            var repository = PlaceReader.key(manifest.kind(), REPOSITORY, "");
            var pending = new ArrayDeque<String>();
            var inside = new HashMap<String, List<String>>();
            for (var place : seen) {
                var key = place.key();
                if (!key.startsWith(tool)) continue;
                if (!key.startsWith(repository) && ids.contains(groupId(key))) pending.add(key);
                if (place.parentKey() != null)
                    inside.computeIfAbsent(place.parentKey(), ignored -> new ArrayList<>())
                            .add(key);
            }
            var visited = new HashSet<String>();
            while (!pending.isEmpty()) {
                var key = pending.pop();
                if (!visited.add(key)) continue;
                if (key.startsWith(repository)) found.add(Long.valueOf(key.substring(repository.length())));
                pending.addAll(inside.getOrDefault(key, List.of()));
            }
        }
        return Set.copyOf(found);
    }

    /**
     * Whether the older work of every repository that the reader may read in this tool is imported. Such a repository
     * covers every period, also one before its first work.
     */
    public boolean imported(IntegrationKind tool, long workspaceId, long accountId) {
        var readable = access.features(workspaceId, accountId);
        if (readable.isEmpty()) return true;
        var page = references.page(workspaceId);
        var imported = monitors.ofWorkspace(workspaceId).stream()
                .filter(RepositoryMonitor::historyRead)
                .map(RepositoryMonitor::id)
                .collect(Collectors.toSet());
        return monitors.repositories(workspaceId).stream()
                .filter(row -> readable.containsKey(new RepositoryReadAccess.Source(row.connectionId(), row.id())))
                .filter(row -> {
                    var source = page.onConnection(row.connectionId()).sources().get(row.providerId());
                    return source != null && source.kind().equals(tool);
                })
                .allMatch(row -> imported.contains(row.monitorId()));
    }

    private static Coverage coverage(@Nullable RepositoryMonitor monitor) {
        if (monitor == null) return new Coverage(null, null, false, null);
        var issues = monitor.issuesReadAt();
        var reviews = monitor.changesReadAt();
        return new Coverage(
                null,
                issues == null || reviews == null ? null : issues.isBefore(reviews) ? issues : reviews,
                monitor.historyRead() && monitor.unavailableSince() == null,
                null);
    }

    private static Place place(Node node, boolean admin, Map<String, Node> nodes) {
        var manifest = node.source.manifest();
        var noun = manifest.placeKinds().stream()
                .filter(kind -> kind.code().equals(node.kind))
                .findFirst()
                .orElseThrow()
                .name();
        boolean repository = node.kind.equals(manifest.placeCodes().repository());
        var parent = node.parent == null ? null : nodes.get(node.parent);
        return new Place(
                node.key,
                parent != null && parent.shown ? parent.key : null,
                node.kind,
                new ProviderReference.Visible(
                        "AVAILABLE",
                        node.id,
                        node.referenceKind,
                        node.source.origin(),
                        new ProviderReference.Noun(noun.one(), noun.many()),
                        null,
                        node.title,
                        node.path,
                        node.url,
                        node.avatarUrl,
                        null,
                        null,
                        null),
                List.copyOf(node.connections),
                repository ? either(node.coverage) : Coverage.of(node.coverage),
                !repository && (admin || node.mine));
    }

    /** Two connections to one repository: what either of them read is there. */
    private static Coverage either(List<Coverage> read) {
        return new Coverage(
                null,
                times(read).max(Comparator.naturalOrder()).orElse(null),
                read.stream().anyMatch(Coverage::complete),
                null);
    }

    private static Stream<Instant> times(List<Coverage> read) {
        return read.stream().flatMap(coverage -> Stream.ofNullable(coverage.lastReadAt()));
    }

    @Override
    public List<Member> members(long workspaceId, Collection<Place> asked) {
        var hidden = members.findHiddenUserIdsByWorkspaceId(workspaceId);
        return members(workspaceId, asked, row -> !hidden.contains(row.getUserId()));
    }

    @Override
    public List<Member> ownMemberships(long workspaceId, Collection<Place> asked, long accountId) {
        return members(workspaceId, asked, row -> Objects.equals(row.getAccountId(), accountId));
    }

    private List<Member> members(long workspaceId, Collection<Place> asked, Predicate<ScmPlaceRepository.Held> wanted) {
        var keys = asked.stream().filter(Place::peopleReadable).map(Place::key).collect(Collectors.toSet());
        if (keys.isEmpty()) return List.of();
        var result = new LinkedHashMap<List<Object>, Member>();
        for (var root : mirror.roots(workspaceId)) {
            var organization = root.organization();
            long providerId = organization.getProviderId();
            var source = Objects.requireNonNull(root.page().sources().get(providerId));
            var tool = source.kind();
            var top = PlaceReader.key(tool, ROOT, organization.getId());
            var groups = new HashMap<Long, String>();
            var teamIds = new ArrayList<Long>();
            for (var team : teams.findAllByOrganizationIdAndProviderId(organization.getId(), providerId)) {
                var key = PlaceReader.key(tool, TEAM, team.getId());
                if (team.getNativeId().equals(organization.getNativeId())) continue;
                groups.put(team.getNativeId(), key);
                if (keys.contains(key)) teamIds.add(team.getId());
            }
            groups.put(organization.getNativeId(), top);
            var rows = places.members(
                    workspaceId,
                    keys.contains(top) ? new Long[] {organization.getId()} : new Long[0],
                    teamIds.toArray(Long[]::new));
            for (var row : rows) {
                if (row.getProviderId() != providerId || !wanted.test(row)) continue;
                var place = row.getRoot() ? top : PlaceReader.key(tool, TEAM, row.getPlaceId());
                // "This place itself" is a fact of a direct membership, also if the provider sent no group with it.
                var grantedBy = row.getGrantedBy() != null
                        ? groups.get(row.getGrantedBy())
                        : "DIRECT".equals(row.getOrigin()) ? place : null;
                var member = new Member(
                        place,
                        person(row, root.page()),
                        row.getNativeRole(),
                        origin(row.getOrigin()),
                        grantedBy,
                        row.getExpiresAt());
                result.merge(List.of(place, row.getUserId()), member, (first, second) -> higher(source, first, second));
            }
        }
        return List.copyOf(result.values());
    }

    private static @Nullable MembershipOrigin origin(@Nullable String stored) {
        return Stream.of(MembershipOrigin.values())
                .filter(origin -> origin.name().equals(stored))
                .findFirst()
                .orElse(null);
    }

    /** A direct and an inherited membership can stand side by side. The higher role is the one that counts. */
    private static Member higher(ScmReferences.Source source, Member first, Member second) {
        if (first.role() == null) return second;
        return second.role() != null && source.manifest().inheritedRoleIsHigher(second.role(), first.role())
                ? second
                : first;
    }

    @Override
    public List<Person> people(long workspaceId, long accountId) {
        var hidden = members.findHiddenUserIdsByWorkspaceId(workspaceId);
        var page = references.page(workspaceId);
        var result = new LinkedHashMap<Long, Person>();
        var granted = access.features(workspaceId, accountId);
        var sources =
                granted.keySet().stream().collect(Collectors.groupingBy(RepositoryReadAccess.Source::connectionId));
        for (var entry : sources.entrySet()) {
            var connection = page.onConnection(entry.getKey());
            var issues = entry.getValue().stream()
                    .filter(key -> granted.getOrDefault(key, Set.of()).contains(Feature.ISSUES))
                    .map(RepositoryReadAccess.Source::repositoryId)
                    .toArray(Long[]::new);
            var changes = entry.getValue().stream()
                    .filter(key -> granted.getOrDefault(key, Set.of()).contains(Feature.CHANGES))
                    .map(RepositoryReadAccess.Source::repositoryId)
                    .toArray(Long[]::new);
            if (issues.length == 0 && changes.length == 0) continue;
            for (var row : places.actors(workspaceId, issues, changes)) {
                if (!hidden.contains(row.getUserId()) && connection.sources().containsKey(row.getProviderId()))
                    result.computeIfAbsent(row.getUserId(), ignored -> person(row, connection));
            }
        }
        return List.copyOf(result.values());
    }

    /**
     * The accounts behind stored users, by the connection whose work names them and by user. Two connections can be of
     * one server, so the server alone does not say whose work it is. The caller took the users from work that its reader
     * may open. An account of a server that the connection does not have is left out, and so is each account that a hidden
     * member has or had. Only the reader still finds the accounts that they have linked now.
     */
    public Map<Long, Map<Long, Person>> accounts(
            long workspaceId, long readerAccountId, Map<Long, Set<Long>> usersByConnection) {
        var users = usersByConnection.values().stream()
                .flatMap(Set::stream)
                .distinct()
                .toArray(Long[]::new);
        if (users.length == 0) return Map.of();
        var hidden = members.findHiddenUserIdsByWorkspaceId(workspaceId);
        var rows = places.accounts(workspaceId, users).stream()
                .filter(row -> !hidden.contains(row.getUserId()) || Objects.equals(row.getAccountId(), readerAccountId))
                .toList();
        var page = references.page(workspaceId);
        var result = new HashMap<Long, Map<Long, Person>>();
        usersByConnection.forEach((connectionId, named) -> {
            var connection = page.onConnection(connectionId);
            var known = connection.sources().keySet();
            result.put(
                    connectionId,
                    rows.stream()
                            .filter(row -> named.contains(row.getUserId()) && known.contains(row.getProviderId()))
                            .collect(Collectors.toMap(
                                    ScmPlaceRepository.Account::getUserId, row -> person(row, connection))));
        });
        return result;
    }

    /** The stored users that these members linked. Whether a reader is told so is for the caller to check. */
    public Set<Long> linked(long workspaceId, Collection<Long> accountIds) {
        return accountIds.isEmpty() ? Set.of() : places.linked(workspaceId, accountIds.toArray(Long[]::new));
    }

    /** The teams that have each repository. The caller passes only teams that its reader sees. */
    public Map<Long, List<Long>> teamsByRepository(long workspaceId, Collection<Long> teams) {
        return places.repositoriesOf(workspaceId, teams.toArray(Long[]::new)).stream()
                .collect(Collectors.groupingBy(
                        ScmPlaceRepository.TeamRepositoryId::getRepositoryId,
                        Collectors.mapping(ScmPlaceRepository.TeamRepositoryId::getTeamId, Collectors.toList())));
    }

    private static Person person(ScmPlaceRepository.Account row, ScmReferences.Page page) {
        var source = Objects.requireNonNull(page.sources().get(row.getProviderId()));
        var reference = page.person(
                row.getProviderId(),
                row.getUserId(),
                row.getLogin(),
                row.getName(),
                row.getAvatarUrl(),
                row.getHtmlUrl());
        if (!(reference instanceof ProviderReference.Visible visible))
            throw new IllegalStateException("The page has the source of this account");
        return new Person(
                PlaceReader.key(source.kind(), ACCOUNT, row.getUserId()),
                visible,
                row.getAutomated(),
                row.getAccountId());
    }

    private static Set<Long> ids(List<ScmPlaceRepository.PlaceId> rows, boolean root) {
        return rows.stream()
                .filter(row -> row.getRoot() == root)
                .map(ScmPlaceRepository.PlaceId::getPlaceId)
                .collect(Collectors.toSet());
    }

    private static String path(String path) {
        return path.toLowerCase(Locale.ROOT);
    }
}
