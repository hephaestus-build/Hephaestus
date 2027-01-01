package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind.GITHUB_ISSUE;
import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind.GITHUB_PULL_REQUEST;
import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind.GITHUB_PULL_REQUEST_REVIEW;

import de.tum.cit.aet.hephaestus.context.access.scm.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.Snapshot;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartList;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.git.GitChanges;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.git.GitCommits;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.git.GitFiles;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestChecksSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmReviewHold;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmToolPause;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.workurl.ReviewedWorkUrls;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemChecksSource;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkRead;
import de.tum.cit.aet.hephaestus.context.evidence.capture.CapturedReferences;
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
import java.util.HashMap;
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
    /** The key of the one text of an item. */
    private static final String TEXT = "text";

    private static final Declared FILE = new Declared(
            "One file at the head commit, by its path. Search the files to find one.",
            Set.of(Location.Form.LINES, Location.Form.TEXT),
            false,
            false);
    private static final Declared CHANGED_FILE = new Declared(
            "One changed file with its patch from base to head, by its path. An empty search lists the changed files.",
            Set.of(Location.Form.LINES, Location.Form.TEXT),
            false,
            false);
    private static final Map<String, Kind> KINDS = Map.of(
            GITHUB_PULL_REQUEST,
                    new Kind(
                            "change",
                            "Open the pull request for its title and state, its text, or search the changed files.",
                            "Search by title, repository or #number.",
                            Map.of(
                                    PartType.TEXT,
                                    Declared.text("The description").own(),
                                    PartType.CHANGED_FILE,
                                    CHANGED_FILE,
                                    PartType.COMMIT,
                                    Declared.text("One commit from base to head, by its SHA")
                                            .written(),
                                    PartType.FILE,
                                    FILE,
                                    PartType.CI_JOB,
                                    Declared.text(
                                                    "One check run or status of the head commit. The answer for all of them has the merge decision")
                                            .own(),
                                    PartType.REVIEW,
                                    Declared.text("One submitted review with its decision, in submission order")
                                            .own()
                                            .written(),
                                    PartType.COMMENT,
                                    Declared.text("One comment. Its key starts with issue: or review:")
                                            .own()
                                            .written()),
                            Map.of(
                                    "closes",
                                    "Issues this pull request closes",
                                    "mentions",
                                    "Follow references in the title and description"),
                            List.of("Comments", "Reviews", "Commits", "Files", "Checks")),
            // A submitted review is the part `review` of its pull request. This kind stays until no event names it.
            GITHUB_PULL_REQUEST_REVIEW,
                    new Kind(
                            "review",
                            "Open the submitted review to read its decision, words and reviewed commit.",
                            "Search by repository, pull request number, decision or review text.",
                            Map.of(
                                    PartType.TEXT,
                                    Declared.text("The words of the review").written(),
                                    PartType.REVIEW,
                                    Declared.text("The decision of this review, as the one review of this item")
                                            .own()
                                            .written(),
                                    PartType.COMMENT,
                                    Declared.text("One inline comment submitted with this review")
                                            .own()
                                            .written(),
                                    PartType.CHANGED_FILE,
                                    CHANGED_FILE.own(),
                                    PartType.FILE,
                                    FILE.own(),
                                    PartType.CI_JOB,
                                    Declared.text("One check run or status of the reviewed commit")
                                            .own()),
                            Map.of("reviewOf", "Pull request this review was submitted on"),
                            List.of("Inline comments")),
            GITHUB_ISSUE,
                    new Kind(
                            "issue",
                            "Open the issue or follow its closing pull requests.",
                            "Search by title, repository or #number.",
                            Map.of(
                                    PartType.TEXT,
                                    Declared.text("The description"),
                                    PartType.COMMENT,
                                    Declared.text("One issue comment").own().written()),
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
                            List.of("Comments")));
    /** What only a reader of the files of the repository can open. */
    private static final Set<PartType> NEEDS_FILES =
            Set.of(PartType.COMMIT, PartType.FILE, PartType.REVIEW, PartType.CHANGED_FILE, PartType.CI_JOB);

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

    private static boolean declared(Address address) {
        var kind = KINDS.get(address.kind());
        var type = address.partType().orElse(null);
        return kind != null
                && (type == null || kind.parts().containsKey(type))
                && (!PartType.TEXT.equals(type)
                        || address.partKey().filter(key -> !key.equals(TEXT)).isEmpty());
    }

    private Optional<Work> selected(ItemAccess<Scope> access, Address address) {
        if (!declared(address)) return Optional.empty();
        if (GITHUB_PULL_REQUEST_REVIEW.equals(address.kind())) {
            // The live comparison and check rollup belong to the head, not an earlier reviewed commit.
            return submission(access, address)
                    .flatMap(review -> selection
                            .one(access, review.parent(), true)
                            .filter(parent -> parent.kind().equals(GITHUB_PULL_REQUEST)
                                    && parent.repositoryId() == review.repositoryId()
                                    && parent.version().equals(review.commit())));
        }
        var type = address.partType().orElse(null);
        boolean needsFiles = (type != null && NEEDS_FILES.contains(type))
                || (PartType.COMMENT.equals(type)
                        && address.kind().equals(GITHUB_PULL_REQUEST)
                        && address.partKey()
                                .map(key -> !key.startsWith("issue:"))
                                .orElse(true));
        return selection
                .one(access, address.item(), needsFiles)
                .filter(row -> row.kind().equals(address.kind()));
    }

    /**
     * The review itself, its decision, its words and its inline comments. Its other parts are those of the reviewed
     * commit.
     */
    private static boolean submissionPart(Address address) {
        return GITHUB_PULL_REQUEST_REVIEW.equals(address.kind())
                && address.partType()
                        .filter(type -> !Set.of(PartType.TEXT, PartType.REVIEW, PartType.COMMENT)
                                .contains(type))
                        .isEmpty();
    }

    private Optional<GitHubSelection.Submission> submission(ItemAccess<Scope> access, Address address) {
        return declared(address) ? selection.submission(access, address.item()) : Optional.empty();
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
            return "github:" + row.repositoryId() + ":"
                    + address.partType().map(PartType::wire).orElse("item");
        });
    }

    /**
     * The item with its fields and people. The version is that of the item: the head commit of a pull request.
     */
    private static ItemContent root(Work row) {
        return new ItemContent(row.id(), row.version(), fields(row), people(row), Map.of());
    }

    private static Map<String, String> fields(Work row) {
        var fields = new HashMap<String, String>();
        fields.put("title", row.title());
        if (row.state() != null) fields.put("state", row.state());
        if (row.createdAt() != null) fields.put("createdAt", row.createdAt().toString());
        if (row.closedAt() != null) fields.put("closedAt", row.closedAt().toString());
        if (row.mergedAt() != null) {
            fields.put("mergedAt", row.mergedAt().toString());
            if (row.mergedByAuthor() != null)
                fields.put("mergedByAuthor", row.mergedByAuthor().toString());
        }
        if (GITHUB_PULL_REQUEST.equals(row.kind())) {
            fields.put("head", row.version());
            if (row.base() != null) fields.put("base", row.base());
        }
        return fields;
    }

    private static List<ItemContent.Person> people(Work row) {
        var people = new ArrayList<ItemContent.Person>();
        for (var author : row.writers()) {
            people.add(new ItemContent.Person(ItemContent.Person.AUTHOR, author, null));
            if (row.mergedAt() != null && Boolean.TRUE.equals(row.mergedByAuthor()))
                people.add(new ItemContent.Person(ItemContent.Person.MERGED_BY, author, null));
        }
        return people;
    }

    /** The fields change while the head commit stays. So the answer names their version. */
    private static Answer item(Work row, Address address) {
        if (address.version()
                .filter(version -> !version.equals(row.version()) && !version.equals(row.updated()))
                .isPresent()) return Gap.UNAVAILABLE;
        return new Content(
                new ItemContent(row.id(), row.updated(), fields(row), people(row), Map.of()),
                row.writers(),
                Optional.empty());
    }

    private static PartList text(Work row) {
        return new PartList(
                List.of(new ItemContent.Part(PartType.TEXT, TEXT, row.updated(), ItemContent.Format.TEXT, row.body())),
                Map.of(TEXT, row.writers()),
                Optional.empty());
    }

    /** The comments of a submitted review belong to its pull request, and they stay when the head moves. */
    @Override
    public Optional<Messages> messages(ItemAccess<Scope> access, Address address) {
        if (GITHUB_PULL_REQUEST_REVIEW.equals(address.kind()))
            return submission(access, address)
                    .flatMap(review -> messages(
                            access,
                            Address.item(GITHUB_PULL_REQUEST, review.parent()).parts(PartType.COMMENT)));
        return selected(access, address).flatMap(row -> discussion.messages(row, address));
    }

    @Override
    public ImageRead image(ItemAccess<Scope> access, Address address) {
        if (!address.is(PartType.FILE)) return Gap.UNSUPPORTED;
        var row = selected(access, address).orElse(null);
        return row == null ? Gap.REFUSED : files.image(tree(row), address);
    }

    @Override
    public Answer open(ItemAccess<Scope> access, Address address) {
        var type = address.partType().orElse(null);
        if (submissionPart(address)) {
            var review = submission(access, address).orElse(null);
            if (review == null) return Gap.REFUSED;
            var version = review.address().version();
            if (PartType.COMMENT.equals(type)) {
                var parent = selection.one(access, review.parent(), true).orElse(null);
                if (parent == null) return Gap.REFUSED;
                return discussion.open(parent, address, review.review().partKey());
            }
            if (PartType.TEXT.equals(type))
                return new PartList(List.of(review.text()), Optional.empty()).open(address, version);
            if (PartType.REVIEW.equals(type)) return review.decision().open(address);
            if (address.version().isPresent() && !address.version().equals(version)) return Gap.UNAVAILABLE;
            return new Content(review.content(), Set.of(), Optional.empty());
        }
        var row = selected(access, address).orElse(null);
        if (row == null) return Gap.REFUSED;
        if (type == null) return item(row, address);
        return switch (type.common()) {
            case COMMIT -> commits.open(range(row), address);
            case FILE -> files.open(tree(row), address);
            case CI_JOB ->
                selection.checks(row).<Answer>map(jobs -> jobs.open(address)).orElse(Gap.UNAVAILABLE);
            case REVIEW -> selection.reviews(row).open(address);
            case COMMENT -> discussion.open(row, address, null);
            case CHANGED_FILE -> changes.open(row.change(), address);
            case TEXT -> text(row).open(address, Optional.of(row.updated()));
            case null, default -> Gap.UNSUPPORTED;
        };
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
        return Candidates.gap(gap);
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
        var type = root.partType().orElse(null);
        // A search names the part type: the text and the comments are one call each, the files another.
        if (type == null) return gap(Gap.UNSUPPORTED);
        if (submissionPart(root)) {
            var review = submission(access, root).orElse(null);
            if (review == null) return gap(Gap.REFUSED);
            if (PartType.COMMENT.equals(type)) {
                var parent = selection.one(access, review.parent(), true).orElse(null);
                if (parent == null) return gap(Gap.REFUSED);
                return discussion.search(parent, search, review.review().partKey());
            }
            if (PartType.REVIEW.equals(type)) return review.decision().search(search);
            return new PartList(List.of(review.text()), Optional.empty())
                    .search(search, review.address().version());
        }
        var row = selected(access, root).orElse(null);
        if (row == null) return gap(Gap.REFUSED);
        return switch (type.common()) {
            case COMMIT -> commits.search(range(row), search);
            case FILE -> files.search(tree(row), search);
            case CI_JOB ->
                selection.checks(row).map(jobs -> jobs.search(search)).orElseGet(() -> gap(Gap.UNAVAILABLE));
            case REVIEW -> selection.reviews(row).search(search);
            case COMMENT -> discussion.search(row, search, null);
            case CHANGED_FILE -> changes.search(row.change(), search);
            case TEXT -> text(row).search(search, Optional.of(row.updated()));
            case null, default -> gap(Gap.UNSUPPORTED);
        };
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
        return Optional.of(new ItemContent.Destination(key));
    }

    @Override
    public Optional<Address> parse(ItemAccess<Scope> access, URI origin, URI link) {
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
                    .map(GitHubSelection.Submission::address);
        }
        var scope = access.parameters();
        return subjects.byNumber(scope.workspaceId(), scope.connectionId(), work.repositoryName(), work.number())
                .filter(subject -> work.kind().equals(subject.kind()))
                .flatMap(subject -> selection.one(access, Long.toString(subject.itemId()), false))
                .map(Work::address);
    }

    @Override
    public URI link(ItemAccess<Scope> access, URI origin, Address target) {
        if (GITHUB_PULL_REQUEST_REVIEW.equals(target.kind())) {
            var review = submission(access, target).orElseThrow(SecurityException::new);
            var path = "/" + review.repository() + "/pull/" + review.number();
            if (!PATH.matcher(path).matches()) throw new SecurityException("Invalid GitHub link");
            return origin.resolve(path + "#pullrequestreview-" + review.review().partKey());
        }
        var row = selected(access, target).orElseThrow(SecurityException::new);
        String path = "/" + row.repository() + (row.kind().equals(GITHUB_PULL_REQUEST) ? "/pull/" : "/issues/")
                + row.number();
        if (!PATH.matcher(path).matches()) throw new SecurityException("Invalid GitHub link");
        return origin.resolve(path);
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
