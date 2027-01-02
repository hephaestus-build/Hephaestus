package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind.GITHUB_PROJECT;
import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind.GITHUB_PULL_REQUEST;
import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind.GITHUB_REPOSITORY;

import de.tum.cit.aet.hephaestus.context.access.scm.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.Snapshot;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartList;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestChecksSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmReviewHold;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.workurl.ReviewedWorkUrls;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemChecksSource;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Source;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkRead;
import de.tum.cit.aet.hephaestus.context.evidence.capture.CapturedReferences;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.GitChanges;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.GitCommits;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.GitFiles;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests.Conversation;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubWorkRequests;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubSelection.Work;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanning;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanningViews;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitHubRead implements WorkRead<GitHubScope>, ItemParts<GitHubScope> {
    private static final Pattern PATH =
            Pattern.compile("/([A-Za-z0-9_-]+/[A-Za-z0-9._-]+)/(pull|issues|discussions)/([1-9][0-9]{0,8})");
    private static final Pattern REVIEW = Pattern.compile("pullrequestreview-([1-9][0-9]{0,18})");
    private static final Pattern PLANNING =
            Pattern.compile("/(?:orgs/[A-Za-z0-9_-]+/projects|[A-Za-z0-9_-]+/[A-Za-z0-9._-]+/discussions)/[1-9][0-9]*");

    private static final Pattern PROJECT_VIEW =
            Pattern.compile("(/orgs/[A-Za-z0-9_-]+/projects/[1-9][0-9]*)/views/([1-9][0-9]{0,8})");
    private static final Pattern COMMENT = Pattern.compile("discussioncomment-[1-9][0-9]*");
    /** The key of the one text of an item. */
    private static final String TEXT = "text";

    /** What only a reader of the files of the repository can open. */
    private static final Set<PartType> NEEDS_FILES = Set.of(
            PartType.COMMIT, PartType.FILE, PartType.REVIEW, PartType.THREAD, PartType.CHANGED_FILE, PartType.CI_JOB);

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

    private final ScmItemService pins;
    private final ScmItemSourceAccess permissions;
    private final ScmReviewHold holds;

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

    private final PullRequestChecksSource checkSource;
    private final GitHubPlanningViews views;
    private final GitHubPlanningRead plans;

    @Override
    public Optional<ItemChecksSource> checks() {
        return Optional.of(checkSource);
    }

    @Override
    public ItemParts<GitHubScope> parts() {
        return this;
    }

    @Override
    public Map<String, Kind> kinds() {
        return GitHubManifest.KINDS;
    }

    @Override
    public Optional<Integration.State> current(ConnectionClient client, String item, Optional<String> thread) {
        try {
            return read(client, item, thread);
        } catch (WebClientResponseException refusal) {
            if (!(ProviderReply.classify(ProviderReply.signalOf(refusal), Instant.now())
                    instanceof ProviderReply.NotFound)) throw refusal;
            // GitHub deleted the item or hides it from this connection, and our copy does not know it yet.
            return Optional.empty();
        }
    }

    private Optional<Integration.State> read(ConnectionClient client, String item, Optional<String> thread) {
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
        var state = revision.merged() ? "merged" : Boolean.TRUE.equals(revision.draft()) ? "draft" : revision.state();
        var version = revision.version(pull);
        if (version.isEmpty()) return Optional.empty();
        return Optional.of(new Integration.State(
                new ProviderVersion(version.orElseThrow()), "github:" + subject.nodeId(), conversation.hex(), state));
    }

    private static boolean declared(Address address) {
        var kind = GitHubManifest.KINDS.get(address.kind());
        var type = address.partType().orElse(null);
        return kind != null
                && (type == null || kind.parts().containsKey(type))
                && (!PartType.TEXT.equals(type)
                        || address.partKey().filter(key -> !key.equals(TEXT)).isEmpty());
    }

    private Optional<Work> selected(ItemAccess<GitHubScope> access, Address address) {
        if (!declared(address) || GitHubPlanningRead.supports(address.kind())) return Optional.empty();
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

    @Override
    public boolean visibleToReadersOf(ItemAccess<GitHubScope> access, Address destination, Address target) {
        if (GITHUB_REPOSITORY.equals(target.kind())) {
            var home = selected(access, destination).map(Work::repositoryId);
            return home.isPresent()
                    && repository(access, target)
                            .map(GitHubSelection.Root::repositoryId)
                            .equals(home);
        }
        return selected(access, destination)
                .flatMap(root -> selected(access, target).filter(row -> row.repositoryId() == root.repositoryId()))
                .isPresent();
    }

    @Override
    public Optional<String> visibility(ItemAccess<GitHubScope> access, Address address) {
        if (GITHUB_REPOSITORY.equals(address.kind()))
            return repository(access, address).map(root -> {
                CapturedReferences.repository(root.repositoryId());
                return "github:" + root.repositoryId() + ":repository";
            });
        if (GitHubPlanningRead.supports(address.kind())) {
            if (!declared(address)) return Optional.empty();
            return plans.visibility(access, address);
        }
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
        return new ItemContent(row.id(), row.version(), fields(row), row.people(), Map.of());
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
            if (row.draft() != null) fields.put("draft", row.draft().toString());
            if (row.base() != null) fields.put("base", row.base());
        }
        return fields;
    }

    private Optional<GitHubSelection.Root> repository(ItemAccess<GitHubScope> access, Address address) {
        return address.partType().isPresent() ? Optional.empty() : selection.root(access, address.item());
    }

    /** The facts count the work that this reader can open. So the version is a digest of the fields. */
    private Answer repository(ItemAccess<GitHubScope> access, GitHubSelection.Root root, Address address) {
        var scope = access.parameters();
        // GitHub names the readers of a repository as a whole. So each of them can open its issues and its changes.
        var allowed = scope.system()
                ? Feature.ALL
                : scope.features().getOrDefault(new Source(scope.connectionId(), root.repositoryId()), Set.of());
        var fields = new TreeMap<>(selection.repositoryFacts(access, Long.parseLong(root.id()), allowed));
        fields.put("name", root.name());
        var digest = new CanonicalDigest();
        fields.forEach((name, value) -> digest.add(name).add(value));
        var version = digest.hex();
        if (address.version().filter(asked -> !asked.equals(version)).isPresent()) return Gap.UNAVAILABLE;
        return new Content(
                new ItemContent(root.id(), version, fields, List.of(), Map.of()), Set.of(), Optional.empty());
    }

    /** The fields change while the head commit stays. So the answer names their version. */
    private static Answer item(Work row, Address address) {
        if (address.version()
                .filter(version -> !version.equals(row.version()) && !version.equals(row.updated()))
                .isPresent()) return Gap.UNAVAILABLE;
        return new Content(
                new ItemContent(row.id(), row.updated(), fields(row), row.people(), Map.of()),
                row.writers(),
                Optional.empty());
    }

    private static PartList text(Work row) {
        return new PartList(
                List.of(new ItemContent.Part(PartType.TEXT, TEXT, row.updated(), ItemContent.Format.TEXT, row.body())),
                Map.of(TEXT, row.writers()),
                Optional.empty());
    }

    @Override
    public Optional<Messages> messages(ItemAccess<GitHubScope> access, Address address) {
        return selected(access, address).flatMap(row -> discussion.messages(row, address));
    }

    @Override
    public ImageRead image(ItemAccess<GitHubScope> access, Address address) {
        if (!address.is(PartType.FILE)) return Gap.UNSUPPORTED;
        var row = selected(access, address).orElse(null);
        return row == null ? Gap.REFUSED : files.image(tree(row), address);
    }

    private Optional<PartList> planningParts(ItemAccess<GitHubScope> access, Address address) {
        if (address.partType().filter(GitHubPlanning.VIEW::equals).isEmpty()) return plans.parts(access, address);
        var number = address.partKey().filter(value -> value.matches("[1-9][0-9]{0,8}"));
        if (number.isEmpty()) return Optional.empty();
        var scope = access.parameters();
        String key = number.orElseThrow();
        return plans.root(access, address)
                .flatMap(
                        row -> views.view(scope.workspaceId(), scope.connectionId(), row.node(), Integer.parseInt(key)))
                .map(view -> {
                    var fields = new LinkedHashMap<String, String>();
                    fields.put("id", view.id());
                    fields.put("layout", view.layout());
                    if (view.filter() != null) fields.put("filter", view.filter());
                    var part = new ItemContent.Part(
                                    GitHubPlanning.VIEW, key, view.id(), ItemContent.Format.TEXT, view.name())
                            .fields(fields);
                    return new PartList(List.of(part), Optional.empty()).digested(address);
                });
    }

    @Override
    public Answer open(ItemAccess<GitHubScope> access, Address address) {
        if (GitHubPlanningRead.supports(address.kind())) {
            if (!declared(address)) return Gap.UNSUPPORTED;
            if (address.partType().isPresent())
                return planningParts(access, address)
                        .map(parts -> parts.open(address))
                        .orElse(Gap.REFUSED);
            var row = plans.root(access, address).orElse(null);
            if (row == null) return Gap.REFUSED;
            var content = row.content();
            if (address.version().filter(v -> !v.equals(content.version())).isPresent()) return Gap.UNAVAILABLE;
            var authors = content.people().stream()
                    .filter(person -> person.role().equals(ItemContent.Person.AUTHOR))
                    .map(ItemContent.Person::identity)
                    .collect(Collectors.toSet());
            return Content.by(authors, content, Optional.empty());
        }
        var type = address.partType().orElse(null);
        if (GITHUB_REPOSITORY.equals(address.kind()))
            return repository(access, address)
                    .map(root -> repository(access, root, address))
                    .orElse(Gap.REFUSED);
        var row = selected(access, address).orElse(null);
        if (row == null) return Gap.REFUSED;
        if (type == null) return item(row, address);
        return switch (type.common()) {
            case COMMIT -> commits.open(range(row), address);
            case FILE -> files.open(tree(row), address);
            case CI_JOB ->
                selection.checks(row).<Answer>map(jobs -> jobs.open(address)).orElse(Gap.UNAVAILABLE);
            case REVIEW -> selection.reviews(row).open(address);
            case COMMENT, THREAD -> discussion.open(row, address);
            case CHANGED_FILE -> changes.open(row.change(), address);
            case TEXT -> text(row).open(address, Optional.of(row.updated()));
            case null, default -> Gap.UNSUPPORTED;
        };
    }

    @Override
    public List<ItemContent> list(ItemAccess<GitHubScope> access, int offset, int limit) {
        var work = selection.list(access, offset, limit);
        var page = new ArrayList<ItemContent>();
        work.forEach(row -> page.add(root(row)));
        if (page.size() < limit) {
            int start =
                    work.isEmpty() && offset > 0 ? Math.toIntExact(Math.max(0, offset - selection.count(access))) : 0;
            plans.list(access, start, limit - page.size()).forEach(row -> page.add(planningContent(row)));
        }
        return List.copyOf(page);
    }

    @Override
    public long count(ItemAccess<GitHubScope> access) {
        return selection.count(access) + plans.count(access);
    }

    @Override
    public Optional<ItemContent> get(ItemAccess<GitHubScope> access, String id) {
        return selection
                .one(access, id, false)
                .map(GitHubRead::root)
                .or(() -> plans.one(access, id).map(GitHubRead::planningContent));
    }

    private static ItemContent planningContent(GitHubPlanningRead.Root row) {
        if (row.repository() != 0) CapturedReferences.repository(row.repository());
        return row.content();
    }

    @Override
    public Optional<ItemContent> evidence(ItemAccess<GitHubScope> access, Snapshot snapshot) {
        return get(access, snapshot.item()).filter(value -> value.version().equals(snapshot.evidenceVersion()));
    }

    @Override
    public Matches find(List<ItemAccess<GitHubScope>> grants, Find find) {
        if (GITHUB_REPOSITORY.equals(find.kind())) return Matches.gap(Gap.UNSUPPORTED);
        var page = find.page();
        var rows = GitHubPlanningRead.supports(find.kind()) ? plans.find(grants, find) : selection.find(grants, find);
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
    public Candidates query(ItemAccess<GitHubScope> access, Query query) {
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
        if (GitHubPlanningRead.supports(root.kind())) {
            if (!declared(root)) return gap(Gap.UNSUPPORTED);
            return planningParts(access, root)
                    .map(parts -> parts.search(search))
                    .orElseGet(() -> gap(Gap.REFUSED));
        }
        var row = selected(access, root).orElse(null);
        if (row == null) return gap(Gap.REFUSED);
        return switch (type.common()) {
            case COMMIT -> commits.search(range(row), search);
            case FILE -> files.search(tree(row), search);
            case CI_JOB ->
                selection.checks(row).map(jobs -> jobs.search(search)).orElseGet(() -> gap(Gap.UNAVAILABLE));
            case REVIEW -> selection.reviews(row).search(search);
            case COMMENT, THREAD -> discussion.search(row, search);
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
        String repository = path.matches() ? path.group(1) : null;
        if (repository == null && !planningLink(origin, source)) return List.of();
        var result = new LinkedHashSet<URI>();
        var match = REFERENCE.matcher(text);
        while (match.find()) {
            String project = match.group(1);
            if (project == null) project = repository;
            if (project == null) continue;
            result.add(origin.resolve("/" + project + "/issues/" + match.group(2)));
        }
        return List.copyOf(result);
    }

    private static boolean planningLink(URI origin, URI link) {
        if (link.getRawQuery() != null
                || !Objects.equals(origin.getScheme(), link.getScheme())
                || !Objects.equals(origin.getRawAuthority(), link.getRawAuthority())
                || link.getRawPath() == null) return false;
        String path = link.getRawPath();
        if (link.getRawFragment() == null)
            return PLANNING.matcher(path).matches()
                    || PROJECT_VIEW.matcher(path).matches();
        return COMMENT.matcher(link.getRawFragment()).matches()
                && PLANNING.matcher(path).matches()
                && path.contains("/discussions/");
    }

    @Override
    public Optional<ItemContent.Destination> destination(URI origin, URI link) {
        if (planningLink(origin, link))
            return Optional.of(new ItemContent.Destination(link.getRawPath().toLowerCase(Locale.ROOT)
                    + (link.getRawFragment() == null ? "" : "#" + link.getRawFragment())));
        var work = ReviewedWorkUrls.page(origin, link)
                .flatMap(GitHubManifest::workAddress)
                .orElse(null);
        if (work == null) return Optional.empty();
        String key = work.repositoryName().toLowerCase(Locale.ROOT) + "#" + work.number();
        return Optional.of(new ItemContent.Destination(
                key, review(work, link).map(id -> ItemContent.PartRef.of(PartType.REVIEW, id)), Optional.empty()));
    }

    @Override
    public Optional<Address> parse(ItemAccess<GitHubScope> access, URI origin, URI link) {
        if (planningLink(origin, link)) {
            if (link.getRawFragment() != null) return plans.comment(access, link);
            var view = PROJECT_VIEW.matcher(link.getRawPath());
            if (view.matches())
                return plans.parse(access, origin.resolve(view.group(1)))
                        .filter(project -> project.kind().equals(GITHUB_PROJECT))
                        .map(project -> project.part(GitHubPlanning.VIEW, view.group(2)));
            return plans.parse(access, link);
        }
        var work = ReviewedWorkUrls.page(origin, link)
                .flatMap(GitHubManifest::workAddress)
                .orElse(null);
        if (work == null) return Optional.empty();
        var review = review(work, link);
        var scope = access.parameters();
        return subjects.byNumber(scope.workspaceId(), scope.connectionId(), work.repositoryName(), work.number())
                .filter(subject -> work.kind().equals(subject.kind()))
                .flatMap(subject -> selection.one(access, Long.toString(subject.itemId()), review.isPresent()))
                .map(row -> review.map(id -> Address.item(row.kind(), row.id()).part(PartType.REVIEW, id))
                        .orElseGet(row::address));
    }

    /** The native ID of the submitted review that the link names. */
    private static Optional<String> review(ReviewedWorkUrls.WorkAddress work, URI link) {
        var anchor = link.getRawFragment();
        if (anchor == null || !work.kind().isChange()) return Optional.empty();
        var review = REVIEW.matcher(anchor);
        return review.matches() ? Optional.of(review.group(1)) : Optional.empty();
    }

    @Override
    public URI link(ItemAccess<GitHubScope> access, URI origin, Address target) {
        if (GitHubPlanningRead.supports(target.kind())) {
            var url = plans.link(access, target);
            if (!planningLink(origin, url)) throw new SecurityException("Invalid GitHub link");
            return url;
        }
        var row = selected(access, target).orElseThrow(SecurityException::new);
        String path = "/" + row.repository() + (row.kind().equals(GITHUB_PULL_REQUEST) ? "/pull/" : "/issues/")
                + row.number();
        if (!PATH.matcher(path).matches()) throw new SecurityException("Invalid GitHub link");
        var review = target.partType().filter(PartType.REVIEW::equals).flatMap(_ -> target.partKey());
        return origin.resolve(
                review.map(id -> path + "#pullrequestreview-" + id).orElse(path));
    }
}
