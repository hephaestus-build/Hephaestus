package de.tum.cit.aet.hephaestus.work.integrations.github;

import static de.tum.cit.aet.hephaestus.work.spi.ItemKind.GITHUB_ISSUE;
import static de.tum.cit.aet.hephaestus.work.spi.ItemKind.GITHUB_PULL_REQUEST;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemContent.Target;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemReads.Snapshot;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubRequests;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubRequests.Conversation;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubWorkRequests;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.work.api.ItemImports;
import de.tum.cit.aet.hephaestus.work.integrations.github.GitHubSelection.Scope;
import de.tum.cit.aet.hephaestus.work.integrations.github.GitHubSelection.Work;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHPullRequest;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHPullRequestConnection;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.GitHubPullRequestProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.dto.GitHubPullRequestDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.net.URI;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitHubRead implements Integration.Read<GHPullRequest, ClientGraphQlResponse, Scope>, ItemParts<Scope> {
    private static final Pattern PATH = Pattern.compile("/([A-Za-z0-9_-]+/[A-Za-z0-9._-]+)/(pull|issues)/([1-9][0-9]{0,8})");
    private static final Map<String, Kind> KINDS = Map.of(
            GITHUB_PULL_REQUEST, new Kind("change", "Open the description or search the changed files.",
                    "Search by title, repository or #number.", Map.of("description", "Title and description",
                    "change", "File patches at a head commit"), Map.of("closes", "Issues this pull request closes")),
            GITHUB_ISSUE, new Kind("issue", "Open the issue or follow its closing pull requests.",
                    "Search by title, repository or #number.", Map.of("description", "Title and description"),
                    Map.of("closes", "Pull requests that close this issue")));
    private final GitHubSelection selection;
    private final GitHubSubjects subjects;
    private final GitHubChanges changes;
    private final RepositoryRepository repositories;
    private final GitHubPullRequestProcessor processor;
    private final ItemImports imports;
    private final JdbcClient jdbc;

    @Override
    public ItemParts<Scope> parts() {
        return this;
    }

    @Override
    public Map<String, Kind> kinds() {
        return KINDS;
    }

    @Override
    public Optional<Integration.State> current(ConnectionClient client, String item, Optional<String> thread) {
        var receiver = client.receiver();
        var subject = subjects.find(receiver.workspaceId(), receiver.connectionId(), Long.parseLong(item)).orElse(null);
        if (subject == null) return Optional.empty();
        boolean pull = GITHUB_PULL_REQUEST.equals(subject.kind().value());
        var at = new Conversation(subject.nameWithOwner(), subject.number(), pull, Optional.empty());
        var revision = client.send(GitHubWorkRequests.REVISION, at);
        if (!subject.nodeId().equals(revision.node()) || revision.state() == null || revision.locked())
            return Optional.empty();
        var conversation = new CanonicalDigest().addNullable(Objects.toString(revision.updated(), null));
        if (thread.isPresent()) {
            String key = thread.orElseThrow();
            boolean review = !key.startsWith("issue:");
            if (review && !pull) return Optional.empty();
            var target = new Conversation(at.repository(), at.number(), review, Optional.empty());
            var messages = client.send(GitHubRequests.MESSAGES, target);
            if (messages.stream().noneMatch(message -> message.parent() == null
                    && key.equals(review ? Long.toString(message.id()) : target.prefix() + message.id())))
                return Optional.empty();
            messages.stream().filter(message -> key.equals(review
                            ? Long.toString(message.parent() == null ? message.id() : message.parent())
                            : target.prefix() + message.id()))
                    .sorted(Comparator.comparingLong(GitHubRequests.Message::id))
                    .forEach(message -> conversation.add(target.prefix() + message.id())
                            .addNullable(message.user() == null ? null : Long.toString(message.user().id()))
                            .addNullable(message.body()));
        }
        var state = revision.merged() ? "merged" : revision.draft() ? "draft" : revision.state();
        var version = revision.version(pull);
        if (version.isEmpty()) return Optional.empty();
        return Optional.of(new Integration.State(version.orElseThrow(), "github:" + subject.nodeId(), conversation.hex(), state));
    }

    private Optional<Work> selected(ItemAccess<Scope> access, Address address) {
        var kind = KINDS.get(address.kind());
        if (kind == null || !kind.parts().containsKey(address.part())) return Optional.empty();
        boolean files = address.part().equals("change");
        if (!files && address.member().isPresent()) return Optional.empty();
        return selection.one(access, address.item(), files).filter(row -> row.kind().equals(address.kind()));
    }

    @Override
    public Optional<String> visibility(ItemAccess<Scope> access, Address address) {
        return selected(access, address).map(row -> "github:" + row.repositoryId() + ":" + address.part());
    }

    private static ItemContent description(Work row) {
        return new ItemContent(row.id(), row.updated(), List.of(
                new ItemContent.Part("title", ItemContent.Kind.TEXT, row.title(), List.of()),
                new ItemContent.Part("body", ItemContent.Kind.TEXT, row.body(), List.of())));
    }

    @Override
    public Answer open(ItemAccess<Scope> access, Address address) {
        var row = selected(access, address).orElse(null);
        if (row == null) return Gap.REFUSED;
        if (address.part().equals("change"))
            return changes.open(row.pull(address.version().orElse(row.version())), address);
        if (address.version().filter(v -> !v.equals(row.updated())).isPresent()) return Gap.UNAVAILABLE;
        return new Content(description(row), row.writers(), Optional.empty());
    }

    @Override
    public List<ItemContent> list(ItemAccess<Scope> access, int offset, int limit) {
        return selection.list(access, offset, limit).stream().map(GitHubRead::description).toList();
    }

    @Override
    public long count(ItemAccess<Scope> access) {
        return selection.count(access);
    }

    @Override
    public Optional<ItemContent> get(ItemAccess<Scope> access, String id) {
        return selection.one(access, id, false).map(GitHubRead::description);
    }

    @Override
    public Optional<ItemContent> evidence(ItemAccess<Scope> access, Snapshot snapshot) {
        return get(access, snapshot.item()).filter(value -> value.version().equals(snapshot.evidenceVersion()));
    }

    @Override
    public Matches find(List<ItemAccess<Scope>> grants, Find find) {
        var chosen = new HashMap<String, Work>();
        var order = Comparator.comparing(Work::acting).reversed().thenComparingLong(row -> row.receiver().connectionId());
        for (var access : grants)
            for (var row : selection.find(access, find.kind()))
                chosen.merge(row.id(), row, (a, b) -> order.compare(a, b) <= 0 ? a : b);
        String filter = find.filter().strip().toLowerCase(Locale.ROOT);
        var page = find.page();
        var rows = chosen.values().stream()
                .filter(row -> (row.repository() + "#" + row.number() + " " + row.title()).toLowerCase(Locale.ROOT).contains(filter))
                .sorted(Comparator.comparingLong(row -> Long.parseLong(row.id())))
                .skip(page.offset()).limit(page.limit() + 1L)
                .map(row -> new Located(row.receiver().connectionId(), row.address(), Optional.empty())).toList();
        return new Matches(rows.stream().limit(page.limit()).toList(), Optional.of(Gap.INCOMPLETE),
                next(page, rows.size()), Optional.empty());
    }

    private static Optional<Page> next(Page page, int count) {
        return count > page.limit() ? Optional.of(new Page(page.offset() + page.limit(), page.limit())) : Optional.empty();
    }

    private static Candidates gap(Gap gap) {
        return new Candidates(List.of(), Optional.of(gap), Optional.empty(), Optional.empty());
    }

    @Override
    public Candidates query(ItemAccess<Scope> access, Query query) {
        if (query instanceof Find find) {
            var result = find(List.of(access), find);
            return new Candidates(result.items().stream().map(Located::address).toList(), result.gap(), result.next(), result.completeAt());
        }
        var root = query instanceof Search search ? search.root() : ((Follow) query).root();
        var row = selected(access, root).orElse(null);
        if (row == null) return gap(Gap.REFUSED);
        if (query instanceof Search search && root.part().equals("change"))
            return changes.search(row.pull(root.version().orElse(row.version())), search);
        String version = root.part().equals("change") ? row.version() : row.updated();
        if (root.version().filter(value -> !value.equals(version)).isPresent()) return gap(Gap.UNAVAILABLE);
        var page = query.page();
        if (query instanceof Search search) {
            if (page.offset() != 0) return gap(Gap.INCOMPLETE);
            boolean found = description(row).parts().stream().anyMatch(part ->
                    part.content().toLowerCase(Locale.ROOT).contains(search.text().toLowerCase(Locale.ROOT)));
            return new Candidates(found ? List.of(row.address()) : List.of(), Optional.empty(),
                    Optional.empty(), Optional.of(version));
        }
        var follow = (Follow) query;
        if (!follow.relation().equals("closes") || follow.incoming() != row.kind().equals(GITHUB_ISSUE))
            return gap(Gap.UNSUPPORTED);
        var linked = selection.follow(access, row, page.offset(), page.limit() + 1);
        // A missing local issue cannot disprove a link to a repository outside the selection.
        return new Candidates(linked.stream().limit(page.limit()).map(Work::address).toList(),
                Optional.of(Gap.INCOMPLETE), next(page, linked.size()), Optional.empty());
    }

    @Override
    public Optional<Target> parse(ItemAccess<Scope> access, URI origin, URI link) {
        if (!Objects.equals(origin.getScheme(), link.getScheme()) || !Objects.equals(origin.getRawAuthority(), link.getRawAuthority())
                || link.getRawQuery() != null || link.getRawFragment() != null || link.getRawPath() == null) return Optional.empty();
        var matcher = PATH.matcher(link.getRawPath());
        if (!matcher.matches()) return Optional.empty();
        var scope = access.parameters();
        String expected = matcher.group(2).equals("pull") ? GITHUB_PULL_REQUEST : GITHUB_ISSUE;
        return subjects.byNumber(scope.workspaceId(), scope.connectionId(), matcher.group(1), Integer.parseInt(matcher.group(3)))
                .filter(subject -> expected.equals(subject.kind().value()))
                .flatMap(subject -> selection.one(access, Long.toString(subject.itemId()), false))
                .map(row -> new Target(row.address(), Optional.empty()));
    }

    @Override
    public URI link(ItemAccess<Scope> access, URI origin, Target target) {
        var row = selected(access, target.address()).orElseThrow(SecurityException::new);
        String path = "/" + row.repository() + (row.kind().equals(GITHUB_PULL_REQUEST) ? "/pull/" : "/issues/") + row.number();
        if (!PATH.matcher(path).matches()) throw new SecurityException("Invalid GitHub link");
        return origin.resolve(path);
    }

    @Override
    public Optional<String> locate(String place, ItemContent current) {
        return current.parts().stream().map(ItemContent.Part::place).filter(place::equals).findFirst();
    }

    @Override
    public void sync(SyncRun<GHPullRequest, ClientGraphQlResponse> run) {
        var type = run.itemType(GITHUB_PULL_REQUEST);
        for (var selected : run.selections(GITHUB_PULL_REQUEST)) {
            var listing = type.listing(selected.container(), selected.list());
            while (!listing.isComplete()) {
                var page = listing.fetchNextPage();
                var pulls = Objects.requireNonNull(page.content().field("repository.pullRequests")
                        .toEntity(GHPullRequestConnection.class));
                var nodes = Objects.requireNonNull(pulls.getNodes());
                if (!page.ids().equals(nodes.stream().map(node -> Objects.toString(node.getFullDatabaseId())).toList()))
                    throw new IllegalStateException("Incomplete pull request identities");
                for (var node : nodes)
                    run.write(node, pull -> store(run, selected.container(), pull));
            }
        }
    }

    private SyncRun.Saved store(SyncRun<GHPullRequest, ClientGraphQlResponse> run, String path, GHPullRequest node) {
        var principal = run.client().principal();
        var source = new WorkspaceConnectionRef(IntegrationKind.GITHUB, principal.workspace(), principal.team(), principal.connection());
        var repository = repositories.findByNameWithOwnerAndProviderId(path, principal.server()).orElseThrow();
        long root = jdbc.sql("""
                SELECT i.id FROM item i JOIN item_connection c ON c.workspace_id=i.workspace_id AND c.item_id=i.id
                JOIN github.connected_repository r ON r.connection_id=c.connection_id AND r.workspace_id=c.workspace_id
                 AND r.provider_id=i.server_id AND CAST(r.native_id AS text)=i.native_id
                WHERE i.workspace_id=? AND c.connection_id=? AND i.kind='github.repository' AND i.removed_at IS NULL
                  AND r.provider_id=? AND r.native_id=? AND r.name_with_owner=? FOR SHARE OF r,c
                """).params(principal.workspace(), principal.connection(), principal.server(), repository.getNativeId(), path)
                .query(Long.class).single();
        var dto = Objects.requireNonNull(GitHubPullRequestDTO.fromPullRequest(node));
        var stored = processor.process(dto, ProcessingContext.forSync(principal.workspace(), repository, IdentityProviderType.GITHUB));
        if (stored == null) return SyncRun.Saved.STALE;
        imports.supply(source, run.version(), new ItemKind(GITHUB_PULL_REQUEST),
                Objects.requireNonNull(dto.databaseId()).toString(), root);
        return SyncRun.Saved.STORED;
    }
}
