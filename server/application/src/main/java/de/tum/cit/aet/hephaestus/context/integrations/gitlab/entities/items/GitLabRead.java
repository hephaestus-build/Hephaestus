package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind.GITLAB_MERGE_REQUEST;
import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind.GITLAB_WORK_ITEM;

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
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmReviewHold;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmToolPause;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.workurl.ReviewedWorkUrls;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkRead;
import de.tum.cit.aet.hephaestus.context.evidence.capture.CapturedReferences;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabNotes;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSelection.Scope;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSelection.Work;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.status.GitLabIntegrationSyncRunner;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.net.URI;
import java.util.ArrayList;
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
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitLabRead implements WorkRead<Void, Void, Scope>, ItemParts<Scope> {
    private static final Pattern PATH = Pattern.compile(
            "/([A-Za-z0-9_-][A-Za-z0-9._-]*(?:/[A-Za-z0-9_-][A-Za-z0-9._-]*)+)/-/(merge_requests|issues)/([1-9][0-9]{0,8})");
    private static final Map<String, Kind> KINDS = Map.of(
            GITLAB_MERGE_REQUEST,
                    new Kind(
                            "change",
                            "Open the description or search the changed files.",
                            "Search by title, project or !number.",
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
                                    "Search or open a note in a discussion",
                                    "checks",
                                    "The tested commit and reported test failures"),
                            Map.of(
                                    "closes",
                                    "Issues this merge request closes",
                                    "mentions",
                                    "Follow references in the title and description"),
                            Set.of("description", "reviews", "checks", "discussion"),
                            Set.of("discussion", "reviews", "commits"),
                            Set.of(),
                            List.of("Discussion", "Reviews", "Commits", "Files")),
            GITLAB_WORK_ITEM,
                    new Kind(
                            "issue",
                            "Open the issue or follow its closing merge requests.",
                            "Search by title, project or #number.",
                            Map.of("description", "Title and description", "discussion", "Issue notes"),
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
                            Set.of("discussion"),
                            Set.of("discussion"),
                            Set.of(),
                            List.of("Discussion")));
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
        if (kind == null || !kind.parts().containsKey(address.part())) return Optional.empty();
        // Visibility of a pipeline can be narrower than visibility of a merge request or its files.
        boolean needsFiles =
                Set.of("commits", "repository", "reviews", "change", "checks").contains(address.part());
        if (address.member().isPresent() && Set.of("description", "checks").contains(address.part()))
            return Optional.empty();
        return selection
                .one(access, address.item(), needsFiles)
                .filter(row -> row.kind().equals(address.kind()))
                .filter(row -> !address.part().equals("checks")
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
            return "gitlab:" + row.repositoryId() + ":" + address.part();
        });
    }

    @Override
    public boolean restricted(ItemAccess<Scope> access, Address address) {
        return address.part().equals("checks") && access.parameters().internalChecks();
    }

    @Override
    public Optional<String> sharedPart(String kind) {
        if (!KINDS.containsKey(kind)) return Optional.empty();
        return Optional.of(GITLAB_MERGE_REQUEST.equals(kind) ? "change" : "description");
    }

    private static ItemContent root(Work row) {
        if (!GITLAB_MERGE_REQUEST.equals(row.kind())) return description(row);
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

    @Override
    public Optional<Messages> discussion(ItemAccess<Scope> access, Address address) {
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
        if (address.part().equals("checks"))
            return checks.open(row, access.parameters().origin(), address.version());
        if (address.part().equals("change")) return changes.open(row.change(), address);
        if (address.version().filter(v -> !v.equals(row.updated())).isPresent()) return Gap.UNAVAILABLE;
        return new Content(description(row), row.writers(), Optional.empty());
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
        var row = selected(access, root).orElse(null);
        if (row == null) return gap(Gap.REFUSED);
        if (root.part().equals("commits")) return commits.search(range(row), search);
        if (root.part().equals("repository")) return files.search(tree(row), search);
        if (root.part().equals("reviews")) return selection.reviews(row).search(search);
        if (root.part().equals("discussion")) return discussion.search(row, search);
        if (root.part().equals("checks")) {
            if (search.page().offset() != 0) return gap(Gap.INCOMPLETE);
            var result = checks.open(row, access.parameters().origin(), root.version());
            if (result instanceof Gap missing) return gap(missing);
            var report = (Content) result;
            var version = report.value().version();
            var text = search.text().toLowerCase(Locale.ROOT);
            boolean found = report.value().parts().stream()
                    .anyMatch(part -> part.content().toLowerCase(Locale.ROOT).contains(text));
            return new Candidates(
                    found ? List.of(root.at(version)) : List.of(),
                    report.gap(),
                    Optional.empty(),
                    report.gap().isPresent() ? Optional.empty() : Optional.of(version));
        }
        if (root.part().equals("change")) return changes.search(row.change(), search);
        String version = row.updated();
        if (root.version().filter(value -> !value.equals(version)).isPresent()) return gap(Gap.UNAVAILABLE);
        var page = query.page();
        if (page.offset() != 0) return gap(Gap.INCOMPLETE);
        boolean found = description(row).parts().stream()
                .anyMatch(part -> part.content()
                        .toLowerCase(Locale.ROOT)
                        .contains(search.text().toLowerCase(Locale.ROOT)));
        return new Candidates(
                found ? List.of(row.address()) : List.of(), Optional.empty(), Optional.empty(), Optional.of(version));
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
                        work.repositoryName() + (work.kind().isIssue() ? "#" : "!") + work.number(), "description"));
    }

    @Override
    public Optional<Target> parse(ItemAccess<Scope> access, URI origin, URI link) {
        return ReviewedWorkUrls.page(origin, link)
                .flatMap(GitLabManifest::workAddress)
                .flatMap(work -> selection.byNumber(
                        access,
                        work.repositoryName(),
                        work.number(),
                        work.kind().value()))
                .map(row -> new Target(row.address(), Optional.empty()));
    }

    @Override
    public URI link(ItemAccess<Scope> access, URI origin, Target target) {
        var row = selected(access, target.address()).orElseThrow(SecurityException::new);
        String path = "/" + row.path() + (row.kind().equals(GITLAB_MERGE_REQUEST) ? "/-/merge_requests/" : "/-/issues/")
                + row.iid();
        if (!PATH.matcher(path).matches()) throw new SecurityException("Invalid GitLab link");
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
