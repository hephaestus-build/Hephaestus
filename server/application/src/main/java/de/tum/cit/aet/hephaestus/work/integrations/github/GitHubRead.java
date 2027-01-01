package de.tum.cit.aet.hephaestus.work.integrations.github;

import static de.tum.cit.aet.hephaestus.work.spi.ItemKind.GITHUB_ISSUE;
import static de.tum.cit.aet.hephaestus.work.spi.ItemKind.GITHUB_PULL_REQUEST;

import de.tum.cit.aet.hephaestus.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemContent.Target;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemReads.Snapshot;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubRequests;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubRequests.Conversation;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubWorkRequests;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.work.git.GitCommits;
import de.tum.cit.aet.hephaestus.work.git.GitFiles;
import de.tum.cit.aet.hephaestus.work.integrations.github.GitHubSelection.Scope;
import de.tum.cit.aet.hephaestus.work.integrations.github.GitHubSelection.Work;
import de.tum.cit.aet.hephaestus.work.integrations.github.sync.status.GitHubIntegrationSyncRunner;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitHubRead implements Integration.Read<Void, Void, Scope>, ItemParts<Scope> {
    private static final Pattern PATH =
            Pattern.compile("/([A-Za-z0-9_-]+/[A-Za-z0-9._-]+)/(pull|issues)/([1-9][0-9]{0,8})");
    private static final Map<String, Kind> KINDS = Map.of(
            GITHUB_PULL_REQUEST,
                    new Kind(
                            "change",
                            "Open the description or search the changed files.",
                            "Search by title, repository or #number.",
                            Map.of(
                                    "description",
                                    "Title and description",
                                    "change",
                                    "File patches at a head commit",
                                    "commits",
                                    "Read the commits from base to head, or open one by SHA",
                                    "repository",
                                    "Search files at the head commit and open one by path",
                                    "reviews",
                                    "Read the visible review decisions in submission order",
                                    "discussion",
                                    "Search comments or open one issue: or review: member"),
                            Map.of(
                                    "closes",
                                    "Issues this pull request closes",
                                    "mentions",
                                    "Follow references in the title and description"),
                            Set.of("description", "reviews", "discussion"),
                            Set.of("discussion", "reviews", "commits")),
            GITHUB_ISSUE,
                    new Kind(
                            "issue",
                            "Open the issue or follow its closing pull requests.",
                            "Search by title, repository or #number.",
                            Map.of("description", "Title and description", "discussion", "Issue comments"),
                            Map.of(
                                    "closes",
                                    "Pull requests that close this issue",
                                    "parent",
                                    "Parent issue or child issues",
                                    "blocks",
                                    "Issues this issue blocks or depends on",
                                    "related",
                                    "Related issues",
                                    "duplicate",
                                    "Original issue or its duplicates",
                                    "mentions",
                                    "Follow references in the title and description"),
                            Set.of("discussion"),
                            Set.of("discussion")));
    private final GitFiles files;
    private final GitCommits commits;
    private final GitHubSelection selection;

    private static GitCommits.Range range(Work row) {
        return new GitCommits.Range(
                new RepositoryKey(row.receiver().workspaceId(), row.repositoryId()), row.base(), row.version());
    }

    private static GitFiles.Tree tree(Work row) {
        return new GitFiles.Tree(
                new RepositoryKey(row.receiver().workspaceId(), row.repositoryId()), row.version(), row.writers());
    }

    private final GitHubSubjects subjects;
    private final GitHubChanges changes;
    private final GitHubDiscussion discussion;
    private final GitHubIntegrationSyncRunner sync;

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
        var subject = subjects.find(receiver.workspaceId(), receiver.connectionId(), Long.parseLong(item))
                .orElse(null);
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
            if (messages.stream()
                    .noneMatch(message -> message.parent() == null
                            && key.equals(review ? Long.toString(message.id()) : target.prefix() + message.id())))
                return Optional.empty();
            messages.stream()
                    .filter(message -> key.equals(
                            review
                                    ? Long.toString(message.parent() == null ? message.id() : message.parent())
                                    : target.prefix() + message.id()))
                    .sorted(Comparator.comparingLong(GitHubRequests.Message::id))
                    .forEach(message -> conversation
                            .add(target.prefix() + message.id())
                            .addNullable(
                                    message.user() == null
                                            ? null
                                            : Long.toString(message.user().id()))
                            .addNullable(message.body()));
        }
        var state = revision.merged() ? "merged" : revision.draft() ? "draft" : revision.state();
        var version = revision.version(pull);
        if (version.isEmpty()) return Optional.empty();
        return Optional.of(new Integration.State(
                new ProviderVersion(version.orElseThrow()), "github:" + subject.nodeId(), conversation.hex(), state));
    }

    private Optional<Work> selected(ItemAccess<Scope> access, Address address) {
        var kind = KINDS.get(address.kind());
        if (kind == null || !kind.parts().containsKey(address.part())) return Optional.empty();
        boolean comments = address.part().equals("discussion");
        boolean needsFiles =
                Set.of("commits", "repository", "reviews", "change").contains(address.part())
                        || (comments
                                && address.kind().equals(GITHUB_PULL_REQUEST)
                                && address.member()
                                        .map(member -> !member.startsWith("issue:"))
                                        .orElse(true));
        if (!needsFiles && !comments && address.member().isPresent()) return Optional.empty();
        return selection
                .one(access, address.item(), needsFiles)
                .filter(row -> row.kind().equals(address.kind()));
    }

    @Override
    public Optional<String> visibility(ItemAccess<Scope> access, Address address) {
        return selected(access, address).map(row -> "github:" + row.repositoryId() + ":" + address.part());
    }

    @Override
    public Optional<String> sharedPart(String kind) {
        if (!KINDS.containsKey(kind)) return Optional.empty();
        return Optional.of(GITHUB_PULL_REQUEST.equals(kind) ? "change" : "description");
    }

    private static ItemContent root(Work row) {
        if (!GITHUB_PULL_REQUEST.equals(row.kind())) return description(row);
        return new ItemContent(
                row.id(),
                row.version(),
                List.of(new ItemContent.Part("head", ItemContent.Kind.TEXT, row.version(), List.of())));
    }

    private static ItemContent description(Work row) {
        var parts = new ArrayList<ItemContent.Part>();
        parts.add(new ItemContent.Part("title", ItemContent.Kind.TEXT, row.title(), List.of()));
        parts.add(new ItemContent.Part("body", ItemContent.Kind.TEXT, row.body(), List.of()));
        if (row.state() != null)
            parts.add(new ItemContent.Part("state", ItemContent.Kind.TEXT, row.state(), List.of()));
        if (row.createdAt() != null)
            parts.add(new ItemContent.Part(
                    "createdAt", ItemContent.Kind.TEXT, row.createdAt().toString(), List.of()));
        if (row.closedAt() != null)
            parts.add(new ItemContent.Part(
                    "closedAt", ItemContent.Kind.TEXT, row.closedAt().toString(), List.of()));
        if (row.mergedAt() != null) {
            parts.add(new ItemContent.Part(
                    "mergedAt", ItemContent.Kind.TEXT, row.mergedAt().toString(), List.of()));
            if (row.mergedByAuthor() != null)
                parts.add(new ItemContent.Part(
                        "mergedByAuthor",
                        ItemContent.Kind.TEXT,
                        row.mergedByAuthor().toString(),
                        List.of()));
        }
        return new ItemContent(row.id(), row.updated(), parts);
    }

    @Override
    public ImageRead image(ItemAccess<Scope> access, Address address) {
        if (!address.part().equals("repository")) return Gap.UNSUPPORTED;
        var row = selected(access, address).orElse(null);
        return row == null ? Gap.REFUSED : files.image(tree(row), address);
    }

    @Override
    public Answer open(ItemAccess<Scope> access, Address address) {
        var row = selected(access, address).orElse(null);
        if (row == null) return Gap.REFUSED;
        if (address.part().equals("change") && address.member().isEmpty()) {
            if (address.version().filter(v -> !v.equals(row.version())).isPresent()) return Gap.UNAVAILABLE;
            return new Content(root(row), row.writers(), Optional.empty());
        }
        if (address.part().equals("commits")) return commits.open(range(row), address);
        if (address.part().equals("repository")) return files.open(tree(row), address);
        if (address.part().equals("reviews")) return selection.reviews(row).open(address);
        if (address.part().equals("discussion")) return discussion.open(row, address);
        if (address.part().equals("change"))
            return changes.open(row.pull(address.version().orElse(row.version())), address);
        if (address.version().filter(v -> !v.equals(row.updated())).isPresent()) return Gap.UNAVAILABLE;
        return new Content(description(row), row.writers(), Optional.empty());
    }

    @Override
    public List<ItemContent> list(ItemAccess<Scope> access, int offset, int limit) {
        return selection.list(access, offset, limit).stream()
                .map(GitHubRead::root)
                .toList();
    }

    @Override
    public long count(ItemAccess<Scope> access) {
        return selection.count(access);
    }

    @Override
    public Optional<ItemContent> get(ItemAccess<Scope> access, String id) {
        return selection.one(access, id, false).map(GitHubRead::root);
    }

    @Override
    public Optional<ItemContent> evidence(ItemAccess<Scope> access, Snapshot snapshot) {
        return get(access, snapshot.item()).filter(value -> value.version().equals(snapshot.evidenceVersion()));
    }

    @Override
    public Matches find(List<ItemAccess<Scope>> grants, Find find) {
        var page = find.page();
        var rows = selection.find(grants, find);
        return new Matches(
                rows.stream().limit(page.limit()).toList(),
                Optional.of(Gap.INCOMPLETE),
                next(page, rows.size()),
                Optional.empty());
    }

    private static Optional<Page> next(Page page, int count) {
        return count > page.limit()
                ? Optional.of(new Page(page.offset() + page.limit(), page.limit()))
                : Optional.empty();
    }

    private static Candidates gap(Gap gap) {
        return new Candidates(List.of(), Optional.of(gap), Optional.empty(), Optional.empty());
    }

    @Override
    public Candidates query(ItemAccess<Scope> access, Query query) {
        if (query instanceof Find find) {
            var result = find(List.of(access), find);
            return new Candidates(
                    result.items().stream().map(Located::address).toList(),
                    result.gap(),
                    result.next(),
                    result.completeAt());
        }
        var root = query instanceof Search search ? search.root() : ((Follow) query).root();
        var row = selected(access, root).orElse(null);
        if (row == null) return gap(Gap.REFUSED);
        if (query instanceof Search search && root.part().equals("commits")) return commits.search(range(row), search);
        if (query instanceof Search search && root.part().equals("repository")) return files.search(tree(row), search);
        if (query instanceof Search search && root.part().equals("reviews"))
            return selection.reviews(row).search(search);
        if (query instanceof Search search && root.part().equals("discussion")) return discussion.search(row, search);
        if (query instanceof Search search && root.part().equals("change"))
            return changes.search(row.pull(root.version().orElse(row.version())), search);
        String version = root.part().equals("change") ? row.version() : row.updated();
        if (root.version().filter(value -> !value.equals(version)).isPresent()) return gap(Gap.UNAVAILABLE);
        var page = query.page();
        if (query instanceof Search search) {
            if (page.offset() != 0) return gap(Gap.INCOMPLETE);
            boolean found = description(row).parts().stream()
                    .anyMatch(part -> part.content()
                            .toLowerCase(Locale.ROOT)
                            .contains(search.text().toLowerCase(Locale.ROOT)));
            return new Candidates(
                    found ? List.of(row.address()) : List.of(),
                    Optional.empty(),
                    Optional.empty(),
                    Optional.of(version));
        }
        var follow = (Follow) query;
        if (follow.relation().equals("mentions")) {
            if (follow.incoming() || !root.part().equals("description")) return gap(Gap.UNSUPPORTED);
            return mentions(access, row, page);
        }
        if (!follow.relation().equals("closes")
                || follow.incoming() != row.kind().equals(GITHUB_ISSUE)) return gap(Gap.UNSUPPORTED);
        var linked = selection.follow(access, row, page.offset(), page.limit() + 1);
        // A missing local issue cannot disprove a link to a repository outside the selection.
        var items = linked.stream().limit(page.limit()).map(Work::address).toList();
        var places = new LinkedHashMap<Address, List<String>>();
        for (var item : items)
            places.put(item, List.of(follow.incoming() ? "closedByPullRequestsReferences" : "closingIssuesReferences"));
        return new Candidates(items, Optional.of(Gap.INCOMPLETE), next(page, linked.size()), Optional.empty(), places);
    }

    private static final Pattern REFERENCE = Pattern.compile(
            "(?<![A-Za-z0-9_./#])([A-Za-z0-9_-]++/[A-Za-z0-9_.-]++)?#([1-9][0-9]{0,8})(?![A-Za-z0-9_])");

    private Candidates mentions(ItemAccess<Scope> access, Work source, Page page) {
        var keys = new LinkedHashMap<String, List<String>>();
        for (var part : description(source).parts()) {
            if (!part.place().equals("title") && !part.place().equals("body")) continue;
            var match = REFERENCE.matcher(part.content());
            while (match.find()) {
                String path = Objects.requireNonNullElse(match.group(1), source.repository());
                var key = path.toLowerCase(Locale.ROOT) + "#" + match.group(2);
                var places = keys.computeIfAbsent(key, ignored -> new ArrayList<>());
                if (!places.contains(part.place())) places.add(part.place());
            }
        }
        var items = selection.mentions(access, source, keys.keySet(), page.offset(), page.limit() + 1);
        var places = new LinkedHashMap<Address, List<String>>();
        for (var item : items.stream().limit(page.limit()).toList()) {
            var key = item.repository().toLowerCase(Locale.ROOT) + "#" + item.number();
            places.put(item.address(), Objects.requireNonNull(keys.get(key)));
        }
        return new Candidates(
                List.copyOf(places.keySet()),
                Optional.of(Gap.INCOMPLETE),
                next(page, items.size()),
                Optional.empty(),
                places);
    }

    @Override
    public Optional<Target> parse(ItemAccess<Scope> access, URI origin, URI link) {
        if (!Objects.equals(origin.getScheme(), link.getScheme())
                || !Objects.equals(origin.getRawAuthority(), link.getRawAuthority())
                || link.getRawQuery() != null
                || link.getRawFragment() != null
                || link.getRawPath() == null) return Optional.empty();
        var matcher = PATH.matcher(link.getRawPath());
        if (!matcher.matches()) return Optional.empty();
        var scope = access.parameters();
        String expected = matcher.group(2).equals("pull") ? GITHUB_PULL_REQUEST : GITHUB_ISSUE;
        return subjects.byNumber(
                        scope.workspaceId(), scope.connectionId(), matcher.group(1), Integer.parseInt(matcher.group(3)))
                .filter(subject -> expected.equals(subject.kind().value()))
                .flatMap(subject -> selection.one(access, Long.toString(subject.itemId()), false))
                .map(row -> new Target(row.address(), Optional.empty()));
    }

    @Override
    public URI link(ItemAccess<Scope> access, URI origin, Target target) {
        var row = selected(access, target.address()).orElseThrow(SecurityException::new);
        String path = "/" + row.repository() + (row.kind().equals(GITHUB_PULL_REQUEST) ? "/pull/" : "/issues/")
                + row.number();
        if (!PATH.matcher(path).matches()) throw new SecurityException("Invalid GitHub link");
        return origin.resolve(path);
    }

    @Override
    public Optional<String> locate(String place, ItemContent current) {
        return current.parts().stream()
                .map(ItemContent.Part::place)
                .filter(place::equals)
                .findFirst();
    }

    @Override
    public String schedule() {
        return sync.schedule();
    }

    @Override
    public boolean sourcesWait(Receiver receiver) {
        return sync.sourcesWait(receiver);
    }

    @Override
    public boolean initialOnResume() {
        return sync.initialOnResume();
    }

    @Override
    public boolean supportsBackfill() {
        return sync.supportsBackfill();
    }

    @Override
    public void sync(SyncRun<Void, Void> run) {
        sync.sync(run);
    }
}
