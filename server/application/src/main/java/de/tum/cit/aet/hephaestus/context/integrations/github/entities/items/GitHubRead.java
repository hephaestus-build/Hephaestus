package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind.GITHUB_ISSUE;
import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind.GITHUB_PULL_REQUEST;
import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind.GITHUB_PULL_REQUEST_REVIEW;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Target;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.Snapshot;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.git.GitChanges;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.git.GitCommits;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.git.GitFiles;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestChecksSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmReviewHold;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmToolPause;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.workurl.ReviewedWorkUrls;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemChecksSource;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkRead;
import de.tum.cit.aet.hephaestus.context.evidence.capture.CapturedReferences;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests.Conversation;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubWorkRequests;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubSelection.Scope;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubSelection.Work;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.status.GitHubIntegrationSyncRunner;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitHubRead implements WorkRead<Void, Void, Scope>, ItemParts<Scope> {
    private static final Pattern PATH =
            Pattern.compile("/([A-Za-z0-9_-]+/[A-Za-z0-9._-]+)/(pull|issues)/([1-9][0-9]{0,8})");
    private static final Pattern REVIEW = Pattern.compile("pullrequestreview-([1-9][0-9]{0,18})");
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
                                    "checks",
                                    "Check runs and statuses on the head commit, with the merge decision kept separate",
                                    "reviews",
                                    "Read the visible review decisions in submission order",
                                    "discussion",
                                    "Search comments or open one issue: or review: member"),
                            Map.of(
                                    "closes",
                                    "Issues this pull request closes",
                                    "reviewOf",
                                    "Submitted reviews of this pull request",
                                    "mentions",
                                    "Follow references in the title and description"),
                            Set.of("description", "reviews", "checks", "discussion"),
                            Set.of("discussion", "reviews", "commits"),
                            Set.of(),
                            List.of("Discussion", "Reviews", "Commits", "Files", "Checks")),
            GITHUB_PULL_REQUEST_REVIEW,
                    new Kind(
                            "review",
                            "Open the submitted review to read its decision, words and reviewed commit.",
                            "Search by repository, pull request number, decision or review text.",
                            Map.of(
                                    "description", "Submitted decision, reviewer, time and review body",
                                    "discussion", "Inline comments submitted with this review",
                                    "reviews", "The decision on this submission",
                                    "change", "Changes at the reviewed commit",
                                    "repository", "Files at the reviewed commit",
                                    "checks", "Check runs and statuses at the reviewed commit"),
                            Map.of("reviewOf", "Pull request this review was submitted on"),
                            Set.of("discussion", "reviews", "checks", "repository", "change"),
                            Set.of("description", "discussion", "reviews"),
                            Set.of(),
                            List.of("Inline comments")),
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
                            Set.of("discussion"),
                            Set.of(),
                            List.of("Discussion")));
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
    private final GitChanges changes;
    private final GitHubDiscussion discussion;
    private final GitHubIntegrationSyncRunner sync;

    private final ScmItemService pins;
    private final ScmItemSourceAccess permissions;
    private final ScmReviewHold holds;
    private final ScmToolPause pauses;

    @Override
    public ScmItemService pins() {
        return pins;
    }

    @Override
    public ScmItemSourceAccess permissions() {
        return permissions;
    }

    @Override
    public Optional<ReviewRequestReason> hold(ItemSnapshot pinned, @Nullable UUID eventId) {
        return holds.hold(pinned, eventId);
    }

    @Override
    public boolean paused(ItemRef item) {
        return pauses.paused(item);
    }

    private final PullRequestChecksSource checkSource;

    @Override
    public Optional<ItemChecksSource> checks() {
        return Optional.of(checkSource);
    }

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
        if (GITHUB_PULL_REQUEST_REVIEW.equals(address.kind())) {
            // The live comparison and check rollup belong to the head, not an earlier reviewed commit.
            return submission(access, address)
                    .flatMap(review -> selection
                            .one(access, review.parent(), true)
                            .filter(parent -> parent.kind().equals(GITHUB_PULL_REQUEST)
                                    && parent.repositoryId() == review.repositoryId()
                                    && parent.version().equals(review.commit())));
        }
        boolean comments = address.part().equals("discussion");
        boolean needsFiles =
                Set.of("commits", "repository", "reviews", "change", "checks").contains(address.part())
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

    private static boolean submissionPart(Address address) {
        return GITHUB_PULL_REQUEST_REVIEW.equals(address.kind())
                && Set.of("description", "discussion", "reviews").contains(address.part());
    }

    private Optional<GitHubSelection.Submission> submission(ItemAccess<Scope> access, Address address) {
        var kind = KINDS.get(address.kind());
        if (kind == null
                || !kind.parts().containsKey(address.part())
                || (address.part().equals("description") && address.member().isPresent())) return Optional.empty();
        return selection.submission(access, address.item());
    }

    @Override
    public boolean visibleToReadersOf(ItemAccess<Scope> access, Address destination, Address target) {
        boolean fromReview = GITHUB_PULL_REQUEST_REVIEW.equals(destination.kind());
        if (fromReview || GITHUB_PULL_REQUEST_REVIEW.equals(target.kind())) {
            var pull = fromReview ? target : destination;
            return submission(access, fromReview ? destination : target)
                    .filter(review -> review.parent().equals(pull.item()))
                    .flatMap(review -> selected(access, pull))
                    .isPresent();
        }
        return selected(access, destination)
                .flatMap(root -> selected(access, target).filter(row -> row.repositoryId() == root.repositoryId()))
                .isPresent();
    }

    @Override
    public Optional<String> visibility(ItemAccess<Scope> access, Address address) {
        if (GITHUB_PULL_REQUEST_REVIEW.equals(address.kind()))
            return submission(access, address).map(review -> {
                CapturedReferences.repository(review.repositoryId());
                return "github:" + review.repositoryId() + ":review";
            });
        return selected(access, address).map(row -> {
            CapturedReferences.repository(row.repositoryId());
            return "github:" + row.repositoryId() + ":" + address.part();
        });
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
    public Optional<String> discussionPart(String kind) {
        return Optional.of("discussion");
    }

    /** The comments of a submitted review belong to its pull request, and they stay when the head moves. */
    @Override
    public Optional<Messages> discussion(ItemAccess<Scope> access, Address address) {
        if (GITHUB_PULL_REQUEST_REVIEW.equals(address.kind()))
            return submission(access, address)
                    .flatMap(review -> discussion(
                            access,
                            new Address(
                                    GITHUB_PULL_REQUEST,
                                    review.parent(),
                                    address.part(),
                                    Optional.empty(),
                                    Optional.empty())));
        return selected(access, address).flatMap(row -> discussion.messages(row, address));
    }

    @Override
    public ImageRead image(ItemAccess<Scope> access, Address address) {
        if (!address.part().equals("repository")) return Gap.UNSUPPORTED;
        var row = selected(access, address).orElse(null);
        return row == null ? Gap.REFUSED : files.image(tree(row), address);
    }

    @Override
    public Answer open(ItemAccess<Scope> access, Address address) {
        if (submissionPart(address)) {
            var review = submission(access, address).orElse(null);
            if (review == null) return Gap.REFUSED;
            if (address.part().equals("reviews")) return review.decision().open(address);
            if (address.part().equals("discussion")) {
                var parent = selection.one(access, review.parent(), true).orElse(null);
                if (parent == null) return Gap.REFUSED;
                return discussion.open(parent, address, review.review().key());
            }
            if (address.version().isPresent()
                    && !address.version().equals(review.address().version())) return Gap.UNAVAILABLE;
            return new Content(review.content(), review.review().writers(), Optional.empty());
        }
        var row = selected(access, address).orElse(null);
        if (row == null) return Gap.REFUSED;
        if (address.part().equals("change") && address.member().isEmpty()) {
            if (address.version().filter(v -> !v.equals(row.version())).isPresent()) return Gap.UNAVAILABLE;
            var content =
                    new ItemContent(address.item(), row.version(), root(row).parts());
            return new Content(content, row.writers(), Optional.empty());
        }
        if (address.part().equals("commits")) return commits.open(range(row), address);
        if (address.part().equals("repository")) return files.open(tree(row), address);
        if (address.part().equals("checks"))
            return selection.checks(row).map(report -> report.open(address)).orElse(Gap.UNAVAILABLE);
        if (address.part().equals("reviews")) return selection.reviews(row).open(address);
        if (address.part().equals("discussion")) return discussion.open(row, address, null);
        if (address.part().equals("change")) return changes.open(row.change(), address);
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
        return selection
                .one(access, id, false)
                .map(GitHubRead::root)
                .or(() -> selection.submission(access, id).map(GitHubSelection.Submission::content));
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
        if (!(query instanceof Search search)) return gap(Gap.UNSUPPORTED);
        var root = search.root();
        if (submissionPart(root)) {
            if (root.part().equals("reviews"))
                return submission(access, root)
                        .map(review -> review.decision().search(search))
                        .orElseGet(() -> gap(Gap.REFUSED));
            if (root.part().equals("discussion")) {
                var review = submission(access, root).orElse(null);
                if (review == null) return gap(Gap.REFUSED);
                var parent = selection.one(access, review.parent(), true).orElse(null);
                if (parent == null) return gap(Gap.REFUSED);
                return discussion.search(parent, search, review.review().key());
            }
            var answer = open(access, root);
            if (!(answer instanceof Content content)) return gap((Gap) answer);
            return searchText(search, content.value());
        }
        var row = selected(access, root).orElse(null);
        if (row == null) return gap(Gap.REFUSED);
        if (root.part().equals("commits")) return commits.search(range(row), search);
        if (root.part().equals("repository")) return files.search(tree(row), search);
        if (root.part().equals("checks"))
            return selection.checks(row).map(report -> report.search(search)).orElseGet(() -> gap(Gap.UNAVAILABLE));
        if (root.part().equals("reviews")) return selection.reviews(row).search(search);
        if (root.part().equals("discussion")) return discussion.search(row, search, null);
        if (root.part().equals("change")) return changes.search(row.change(), search);
        String version = row.updated();
        if (root.version().filter(value -> !value.equals(version)).isPresent()) return gap(Gap.UNAVAILABLE);
        return searchText(search, description(row));
    }

    private static Candidates searchText(Search search, ItemContent content) {
        if (search.page().offset() != 0) return gap(Gap.INCOMPLETE);
        boolean found = content.parts().stream()
                .anyMatch(part -> part.content()
                        .toLowerCase(Locale.ROOT)
                        .contains(search.text().toLowerCase(Locale.ROOT)));
        return new Candidates(
                found ? List.of(search.root().at(content.version())) : List.of(),
                Optional.empty(),
                Optional.empty(),
                Optional.of(content.version()));
    }

    private static final Pattern REFERENCE = Pattern.compile(
            "(?<![A-Za-z0-9_./#])([A-Za-z0-9_-]++/[A-Za-z0-9_.-]++)?#([1-9][0-9]{0,8})(?![A-Za-z0-9_])");

    @Override
    public List<URI> references(URI origin, URI source, String text) {
        var path = PATH.matcher(source.getRawPath());
        if (!path.matches()) return List.of();
        var result = new LinkedHashSet<URI>();
        var match = REFERENCE.matcher(text);
        while (match.find()) {
            var project = Objects.requireNonNullElse(match.group(1), path.group(1));
            result.add(origin.resolve("/" + project + "/issues/" + match.group(2)));
        }
        return List.copyOf(result);
    }

    @Override
    public Optional<ItemContent.Destination> destination(URI origin, URI link) {
        var work = ReviewedWorkUrls.page(origin, link)
                .flatMap(GitHubManifest::workAddress)
                .orElse(null);
        if (work == null) return Optional.empty();
        String key = work.repositoryName().toLowerCase(Locale.ROOT) + "#" + work.number();
        var anchor = link.getRawFragment();
        if (anchor != null && anchor.startsWith("pullrequestreview-")) {
            if (!work.kind().isChange() || !REVIEW.matcher(anchor).matches()) return Optional.empty();
            key += "#" + anchor;
        }
        return Optional.of(new ItemContent.Destination(key, "description"));
    }

    @Override
    public Optional<Target> parse(ItemAccess<Scope> access, URI origin, URI link) {
        var work = ReviewedWorkUrls.page(origin, link)
                .flatMap(GitHubManifest::workAddress)
                .orElse(null);
        if (work == null) return Optional.empty();
        var anchor = link.getRawFragment();
        if (anchor != null && anchor.startsWith("pullrequestreview-")) {
            var review = REVIEW.matcher(anchor);
            if (!work.kind().isChange() || !review.matches()) return Optional.empty();
            return selection
                    .submissionAt(access, work.repositoryName(), work.number(), review.group(1))
                    .map(row -> new Target(row.address(), Optional.empty()));
        }
        var scope = access.parameters();
        return subjects.byNumber(scope.workspaceId(), scope.connectionId(), work.repositoryName(), work.number())
                .filter(subject -> work.kind().equals(subject.kind()))
                .flatMap(subject -> selection.one(access, Long.toString(subject.itemId()), false))
                .map(row -> new Target(row.address(), Optional.empty()));
    }

    @Override
    public URI link(ItemAccess<Scope> access, URI origin, Target target) {
        if (GITHUB_PULL_REQUEST_REVIEW.equals(target.address().kind())) {
            var review = submission(access, target.address()).orElseThrow(SecurityException::new);
            var path = "/" + review.repository() + "/pull/" + review.number();
            if (!PATH.matcher(path).matches()) throw new SecurityException("Invalid GitHub link");
            return origin.resolve(path + "#pullrequestreview-" + review.review().key());
        }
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
