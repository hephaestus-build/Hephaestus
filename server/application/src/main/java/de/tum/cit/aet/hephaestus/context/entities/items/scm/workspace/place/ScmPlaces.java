package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.place;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.ScmMemberRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.MonitoredRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.WorkspaceAccessService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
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

/**
 * Organizations, groups, teams and repositories of the source-control tools. Each tool reads its own groups and people
 * ({@link ToolPlaces}). Who may see them is decided here once.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class ScmPlaces implements PlaceReader {
    public static final String ACCOUNT = "account";
    private static final String REPOSITORY = "repository";

    private final ScmReferences references;
    private final RepositoryReadAccess access;
    private final RepositoryMonitors monitors;
    private final WorkspaceAccessService authorization;
    private final ScmMemberRepository members;
    private final StoredAccountRepository accounts;
    private final List<ToolPlaces> tools;

    @Override
    public Set<IntegrationKind> kinds() {
        return tools.stream().map(ToolPlaces::tool).collect(Collectors.toSet());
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
        var nodes = nodes(workspaceId, accountId, page, groups(workspaceId, accountId, page));
        return nodes.values().stream()
                .filter(node -> node.shown)
                .map(node -> place(node, admin, nodes))
                .toList();
    }

    /** The one decision about which places a reader sees: {@code shown} says it for each node. */
    private Map<String, Node> nodes(
            long workspaceId, long accountId, ScmReferences.Page page, List<ToolPlaces.Group> groups) {
        boolean admin = authorization.isAdminWithoutElevation();
        var nodes = new LinkedHashMap<String, Node>();
        // A path is unique on its server only, so each lookup by path stays within one provider.
        var byPath = new HashMap<Long, Map<String, Node>>();

        for (var group : groups) {
            var source = Objects.requireNonNull(
                    page.onConnection(group.connectionId()).sources().get(group.serverId()));
            var node = nodes.computeIfAbsent(
                    group.key(),
                    key -> new Node(
                            source,
                            key,
                            group.kind(),
                            group.referenceKind(),
                            group.referenceId(),
                            group.name(),
                            group.path(),
                            source.pageUrl(group.address())));
            node.connections.add(source.origin());
            node.avatarUrl = group.avatarUrl();
            node.parent = group.parentKey();
            node.mine |= group.mine();
            byPath.computeIfAbsent(group.serverId(), ignored -> new HashMap<>()).put(path(group.path()), node);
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
        return nodes;
    }

    /**
     * The groups of every tool as this reader may know them. An admin of the workspace can show a hidden group again, so
     * they also get the hidden ones. An instance admin who is only a member here reads what a member reads.
     */
    private List<ToolPlaces.Group> groups(long workspaceId, long accountId, ScmReferences.Page page) {
        return groups(workspaceId, accountId, authorization.isAdminWithoutElevation(), page);
    }

    private List<ToolPlaces.Group> groups(
            long workspaceId, long accountId, boolean hiddenToo, ScmReferences.Page page) {
        return tools.stream()
                .flatMap(tool -> tool.groups(workspaceId, accountId, hiddenToo).stream())
                .filter(group ->
                        page.onConnection(group.connectionId()).sources().containsKey(group.serverId()))
                .toList();
    }

    /** @param peopleReadable whether the reader may learn who is in it, also from whose work is in an answer */
    public record Selectable(ToolPlaces.Group group, boolean peopleReadable) {}

    /**
     * The groups and teams that this reader can narrow work to: those that {@link #places} shows them, without what an
     * admin hid.
     */
    public List<Selectable> selectable(long workspaceId, long accountId) {
        boolean admin = authorization.isAdminWithoutElevation();
        var page = references.page(workspaceId);
        var groups = groups(workspaceId, accountId, false, page);
        var nodes = nodes(workspaceId, accountId, page, groups);
        return groups.stream()
                .filter(group -> group.filter() != null && Objects.requireNonNull(nodes.get(group.key())).shown)
                .map(group ->
                        new Selectable(group, peopleReadable(Objects.requireNonNull(nodes.get(group.key())), admin)))
                .toList();
    }

    /**
     * The teams that the tool names to the reader where it shows the work itself, by connection, without what an admin
     * hid. The reader may not see the page of such a team, so it is never offered as a filter.
     */
    public Map<Long, Set<Long>> namedOnWork(long workspaceId, long accountId) {
        return groups(workspaceId, accountId, false, references.page(workspaceId)).stream()
                .filter(group -> group.filter() != null)
                .collect(Collectors.groupingBy(
                        ToolPlaces.Group::connectionId, Collectors.mapping(ToolPlaces.Group::id, Collectors.toSet())));
    }

    /** The open work that asks a team of these stored users, as {@link ToolPlaces#teamRequests} says it. */
    public List<ToolPlaces.TeamRequest> teamRequests(long workspaceId, Set<Long> users) {
        return tools.stream()
                .flatMap(tool -> tool.teamRequests(workspaceId, users).stream())
                .toList();
    }

    /**
     * What belongs to groups that the caller read with {@link #selectable}, and whose people the reader may learn.
     *
     * @param repositories the repositories in them
     * @param members the stored users who are in them
     * @param accounts the current members of the workspace who linked one of {@code members}
     * @param users {@code members}, and every other stored user that {@code accounts} linked
     */
    public record Within(Set<Long> repositories, Set<Long> members, Set<Long> accounts, Set<Long> users) {}

    /** The repositories in groups that the caller read with {@link #selectable}. */
    public Set<Long> repositories(long workspaceId, Set<String> keys) {
        return tools.stream()
                .flatMap(tool -> tool.repositories(workspaceId, keys).stream())
                .collect(Collectors.toSet());
    }

    public Within within(long workspaceId, Set<String> keys) {
        var direct = new HashSet<Long>();
        for (var tool : tools) {
            direct.addAll(tool.ownMembers(workspaceId, keys));
        }
        var users = new HashSet<>(direct);
        var linked = new HashSet<Long>();
        if (!direct.isEmpty()) {
            for (var peer : accounts.peers(workspaceId, direct.toArray(Long[]::new))) {
                linked.add(peer.getAccountId());
                if (peer.getUserId() != null) users.add(peer.getUserId());
            }
        }
        return new Within(repositories(workspaceId, keys), direct, linked, users);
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
                    var source = page.onConnection(row.connectionId()).sources().get(row.serverId());
                    if (source == null) return;
                    var full = row.path();
                    var node = nodes.computeIfAbsent(
                            PlaceReader.key(source.kind(), REPOSITORY, row.id()),
                            key -> new Node(
                                    source,
                                    key,
                                    source.manifest().placeCodes().repository(),
                                    source.kind().name().equals("GITLAB")
                                            ? ScmItemEvents.PROJECT.value()
                                            : ScmItemEvents.REPOSITORY.value(),
                                    Long.toString(row.id()),
                                    full.substring(full.lastIndexOf('/') + 1),
                                    full,
                                    source.pageUrl(full)));
                    node.connections.add(source.origin());
                    node.shown = true;
                    node.coverage.add(coverage(states.get(row.monitorId())));
                    var parent = byPath.getOrDefault(row.serverId(), Map.of())
                            .get(path(full.substring(0, Math.max(0, full.lastIndexOf('/')))));
                    node.parent = parent == null ? null : parent.key;
                });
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
                    var source = page.onConnection(row.connectionId()).sources().get(row.serverId());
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
                !repository && peopleReadable(node, admin));
    }

    private static boolean peopleReadable(Node node, boolean admin) {
        return admin || node.mine;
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

    private List<Member> members(long workspaceId, Collection<Place> asked, Predicate<StoredAccount> wanted) {
        var connections = asked.stream()
                .filter(Place::peopleReadable)
                .collect(Collectors.toMap(
                        Place::key,
                        place -> Long.valueOf(place.connections().getFirst().sourceKey())));
        if (connections.isEmpty()) return List.of();
        var page = references.page(workspaceId);
        var result = new ArrayList<Member>();
        for (var tool : tools) {
            for (var row : tool.members(workspaceId, connections.keySet())) {
                var connection = page.onConnection(Objects.requireNonNull(connections.get(row.placeKey())));
                if (connection.sources().containsKey(row.account().getServerId()) && wanted.test(row.account()))
                    result.add(new Member(
                            row.placeKey(),
                            person(row.account(), connection),
                            row.role(),
                            row.origin(),
                            row.grantedBy(),
                            row.expiresAt()));
            }
        }
        return List.copyOf(result);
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
            var kinds = connection.sources().values().stream()
                    .map(ScmReferences.Source::kind)
                    .collect(Collectors.toSet());
            for (var tool : tools) {
                if (!kinds.contains(tool.tool())) continue;
                for (var row : tool.actors(workspaceId, issues, changes)) {
                    if (!hidden.contains(row.getUserId())
                            && connection.sources().containsKey(row.getServerId()))
                        result.computeIfAbsent(row.getUserId(), ignored -> person(row, connection));
                }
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
        var rows = accounts.accounts(workspaceId, users).stream()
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
                            .filter(row -> named.contains(row.getUserId()) && known.contains(row.getServerId()))
                            .collect(Collectors.toMap(StoredAccount::getUserId, row -> person(row, connection))));
        });
        return result;
    }

    /** The stored users that these members linked. Whether a reader is told so is for the caller to check. */
    public Set<Long> linked(long workspaceId, Collection<Long> accountIds) {
        return accountIds.isEmpty() ? Set.of() : accounts.linked(workspaceId, accountIds.toArray(Long[]::new));
    }

    private static Person person(StoredAccount row, ScmReferences.Page page) {
        var source = Objects.requireNonNull(page.sources().get(row.getServerId()));
        var reference = page.person(
                row.getServerId(),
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

    private static String path(String path) {
        return path.toLowerCase(Locale.ROOT);
    }
}
