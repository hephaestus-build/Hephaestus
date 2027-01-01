package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind.GITLAB_MERGE_REQUEST;
import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind.GITLAB_WORK_ITEM;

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
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmReviewHold;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmToolPause;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.workurl.ReviewedWorkUrls;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkRead;
import de.tum.cit.aet.hephaestus.context.evidence.capture.CapturedReferences;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabNotes;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSelection.Scope;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSelection.Work;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.status.GitLabIntegrationSyncRunner;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitLabRead implements WorkRead<Void, Void, Scope>, ItemParts<Scope> {
    private static final Pattern PATH = Pattern.compile(
            "/([A-Za-z0-9_-][A-Za-z0-9._-]*(?:/[A-Za-z0-9_-][A-Za-z0-9._-]*)+)/-/(merge_requests|issues)/([1-9][0-9]{0,8})");
    /** The key of the one text of an item. */
    private static final String TEXT = "text";

    private static final Map<String, Kind> KINDS = Map.of(
            GITLAB_MERGE_REQUEST,
                    new Kind(
                            "change",
                            "Open the merge request for its title and state, its text, or search the changed files.",
                            "Search by title, project or !number.",
                            Map.of(
                                    PartType.TEXT,
                                    Declared.text("The description").own(),
                                    PartType.CHANGED_FILE,
                                    new Declared(
                                            "One changed file with its patch from base to head, by its path. An empty search lists the changed files.",
                                            Set.of(Location.Form.LINES, Location.Form.TEXT),
                                            false,
                                            false),
                                    PartType.COMMIT,
                                    Declared.text("One commit from base to head, by its SHA")
                                            .written(),
                                    PartType.FILE,
                                    new Declared(
                                            "One file at the head commit, by its path. Search the files to find one.",
                                            Set.of(Location.Form.LINES, Location.Form.TEXT),
                                            false,
                                            false),
                                    PartType.REVIEW,
                                    Declared.text("One review decision of a person, in submission order")
                                            .own()
                                            .written(),
                                    PartType.COMMENT,
                                    Declared.text("One note of a discussion")
                                            .own()
                                            .written(),
                                    PartType.CI_JOB,
                                    Declared.text(
                                                    "One job of the head pipeline with its failed tests. The answer for all of them has the tested commit and the state of the pipeline")
                                            .own()),
                            Map.of(
                                    "closes",
                                    "Issues this merge request closes",
                                    "mentions",
                                    "Follow references in the title and description"),
                            List.of("Comments", "Reviews", "Commits", "Files")),
            GITLAB_WORK_ITEM,
                    new Kind(
                            "issue",
                            "Open the issue or follow its closing merge requests.",
                            "Search by title, project or #number.",
                            Map.of(
                                    PartType.TEXT,
                                    Declared.text("The description"),
                                    PartType.COMMENT,
                                    Declared.text("One note of the issue").own().written()),
                            Map.of(
                                    "closes",
                                    "Merge requests that close this issue",
                                    "parent",
                                    "Parent issue or child issues",
                                    "blocks",
                                    "Issues this issue blocks or depends on",
                                    "related",
                                    "Related issues",
                                    "mentions",
                                    "Follow references in the title and description"),
                            List.of("Comments")));
    /** What only a reader of the files of the project can open. */
    private static final Set<PartType> NEEDS_FILES =
            Set.of(PartType.COMMIT, PartType.FILE, PartType.REVIEW, PartType.CHANGED_FILE, PartType.CI_JOB);

    private final GitFiles files;
    private final GitCommits commits;
    private final GitLabSelection selection;

    private static GitCommits.Range range(Work row) {
        return new GitCommits.Range(
                new RepositoryKey(row.receiver().workspaceId(), row.repositoryId()), row.base(), row.version());
    }

    private static GitFiles.Tree tree(Work row) {
        return new GitFiles.Tree(
                new RepositoryKey(row.receiver().workspaceId(), row.repositoryId()), row.version(), row.writers());
    }

    private final GitChanges changes;
    private final GitLabChecks checks;
    private final GitLabDiscussionReads discussion;
    private final GitLabIntegrationSyncRunner sync;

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
        if (!item.matches("[1-9][0-9]{0,18}")) return Optional.empty();
        var work = selection.current(client.receiver(), Long.parseLong(item)).orElse(null);
        if (work == null) return Optional.empty();
        var subject = work.subject();
        var revision = client.send(GitLabWorkRequests.REVISION, subject);
        if (!revision.matches(subject, work.nativeId())
                || revision.state() == null
                || revision.locked()
                || revision.updated() == null) return Optional.empty();
        var state = revision.draft() ? "draft" : revision.state();
        var conversation = new CanonicalDigest().add(revision.updated().toString());
        if (thread.isPresent()) {
            var discussion = client.send(GitLabNotes.DISCUSSIONS, subject).stream()
                    .filter(d -> d.id().equals(thread.get()) && d.visible(work.nativeId()))
                    .findFirst()
                    .orElse(null);
            if (discussion == null) return Optional.empty();
            for (var note : discussion.notes()) {
                conversation
                        .add(Long.toString(note.id()))
                        .add(Long.toString(note.author().id()))
                        .addNullable(note.body());
            }
        }
        return revision.version(subject.mergeRequest())
                .map(version -> new Integration.State(
                        new ProviderVersion(version),
                        "gitlab:" + work.kind() + ":" + work.nativeId(),
                        conversation.hex(),
                        state));
    }

    private Optional<Work> selected(ItemAccess<Scope> access, Address address) {
        var kind = KINDS.get(address.kind());
        var type = address.partType().orElse(null);
        if (kind == null
                || (type != null && !kind.parts().containsKey(type))
                || (PartType.TEXT.equals(type)
                        && address.partKey().filter(key -> !key.equals(TEXT)).isPresent())) return Optional.empty();
        // Visibility of a pipeline can be narrower than visibility of a merge request or its files.
        return selection
                .one(access, address.item(), type != null && NEEDS_FILES.contains(type))
                .filter(row -> row.kind().equals(address.kind()))
                .filter(row -> !PartType.CI_JOB.equals(type)
                        || access.parameters().internalChecks()
                        || checks.visibleToProjectReaders(row));
    }

    @Override
    public boolean visibleToReadersOf(ItemAccess<Scope> access, Address destination, Address target) {
        return selected(access, destination)
                .filter(root -> selection.visibleToProjectReaders(access, root.repositoryId(), target))
                .isPresent();
    }

    @Override
    public Optional<String> visibility(ItemAccess<Scope> access, Address address) {
        return selected(access, address).map(row -> {
            CapturedReferences.repository(row.repositoryId());
            return "gitlab:" + row.repositoryId() + ":"
                    + address.partType().map(PartType::wire).orElse("item");
        });
    }

    @Override
    public boolean restricted(ItemAccess<Scope> access, Address address) {
        return address.is(PartType.CI_JOB) && access.parameters().internalChecks();
    }

    /**
     * The item with its fields and people. The version is that of the item: the head commit of a merge request.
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
        if (GITLAB_MERGE_REQUEST.equals(row.kind())) {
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

    @Override
    public Optional<Messages> messages(ItemAccess<Scope> access, Address address) {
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
        var row = selected(access, address).orElse(null);
        if (row == null) return Gap.REFUSED;
        var type = address.partType().orElse(null);
        if (type == null) return item(row, address);
        return switch (type.common()) {
            case COMMIT -> commits.open(range(row), address);
            case FILE -> files.open(tree(row), address);
            case REVIEW -> selection.reviews(row).open(address);
            case COMMENT -> discussion.open(row, address);
            case CI_JOB -> checks.open(row, access.parameters().origin(), address);
            case CHANGED_FILE -> changes.open(row.change(), address);
            case TEXT -> text(row).open(address, Optional.of(row.updated()));
            case null, default -> Gap.UNSUPPORTED;
        };
    }

    @Override
    public List<ItemContent> list(ItemAccess<Scope> access, int offset, int limit) {
        return selection.list(access, offset, limit).stream()
                .map(GitLabRead::root)
                .toList();
    }

    @Override
    public long count(ItemAccess<Scope> access) {
        return selection.count(access);
    }

    @Override
    public Optional<ItemContent> get(ItemAccess<Scope> access, String id) {
        return selection.one(access, id, false).map(GitLabRead::root);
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
        // A search names the part type: the text and the notes are one call each, the files another.
        if (type == null) return gap(Gap.UNSUPPORTED);
        var row = selected(access, root).orElse(null);
        if (row == null) return gap(Gap.REFUSED);
        return switch (type.common()) {
            case COMMIT -> commits.search(range(row), search);
            case FILE -> files.search(tree(row), search);
            case REVIEW -> selection.reviews(row).search(search);
            case COMMENT -> discussion.search(row, search);
            case CI_JOB -> checks.search(row, access.parameters().origin(), search);
            case CHANGED_FILE -> changes.search(row.change(), search);
            case TEXT -> text(row).search(search, Optional.of(row.updated()));
            case null, default -> gap(Gap.UNSUPPORTED);
        };
    }

    private static final Pattern REFERENCE = Pattern.compile(
            "(?<![A-Za-z0-9_./#!])([A-Za-z0-9_.-]++(?:/[A-Za-z0-9_.-]++)++)?([#!])([1-9][0-9]{0,8})(?![A-Za-z0-9_])");

    @Override
    public List<URI> references(URI origin, URI source, String text) {
        var path = PATH.matcher(source.getRawPath());
        if (!path.matches()) return List.of();
        var result = new LinkedHashSet<URI>();
        var match = REFERENCE.matcher(text);
        while (match.find()) {
            var project = Objects.requireNonNullElse(match.group(1), path.group(1));
            result.add(origin.resolve("/" + project + (match.group(2).equals("#") ? "/-/issues/" : "/-/merge_requests/")
                    + match.group(3)));
        }
        return List.copyOf(result);
    }

    @Override
    public Optional<ItemContent.Destination> destination(URI origin, URI link) {
        return ReviewedWorkUrls.page(origin, link)
                .flatMap(GitLabManifest::workAddress)
                .map(work -> new ItemContent.Destination(
                        work.repositoryName() + (work.kind().isIssue() ? "#" : "!") + work.number()));
    }

    @Override
    public Optional<Address> parse(ItemAccess<Scope> access, URI origin, URI link) {
        return ReviewedWorkUrls.page(origin, link)
                .flatMap(GitLabManifest::workAddress)
                .flatMap(work -> selection.byNumber(
                        access,
                        work.repositoryName(),
                        work.number(),
                        work.kind().value()))
                .map(Work::address);
    }

    @Override
    public URI link(ItemAccess<Scope> access, URI origin, Address target) {
        var row = selected(access, target).orElseThrow(SecurityException::new);
        String path = "/" + row.path() + (row.kind().equals(GITLAB_MERGE_REQUEST) ? "/-/merge_requests/" : "/-/issues/")
                + row.iid();
        if (!PATH.matcher(path).matches()) throw new SecurityException("Invalid GitLab link");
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
