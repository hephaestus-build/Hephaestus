package de.tum.cit.aet.hephaestus.context.queries.activity.overview;

import static de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidenceReader.plain;
import static de.tum.cit.aet.hephaestus.context.queries.spi.WorkDetailReader.FIRST;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.UserInfoDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.ReviewedDiff;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemReferences;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemTransactions;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmLinks;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ToolWorkRows;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ToolWorkRows.Account;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.label.LabelInfoDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.repository.RepositoryInfoDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWork;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.place.ScmPlaces;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOccurrenceDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkChangesDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkCheckRunsDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkDiscussionsDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkMilestoneDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkTestReportDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkTestSuiteDTO;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.ReviewerDTO;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.TeamRefDTO;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.WorkCommitsDTO;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.WorkItemDTO;
import de.tum.cit.aet.hephaestus.context.queries.spi.WorkDetailReader.HistoryPage;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceRoots;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.text.Collator;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmWorkDetail {
    private static final Collator NAMES = Collator.getInstance(Locale.ROOT);
    private static final Comparator<ReviewerDTO> LISTED = Comparator.comparing(ReviewerDTO::state)
            .thenComparing(reviewer -> reviewer.user().displayName(), NAMES)
            .thenComparing(reviewer -> reviewer.user().login(), NAMES);

    private final ScmItemReferences items;
    private final ScmItemAccess selections;
    private final ScmReferences references;
    private final List<ToolWorkRows> tools;
    private final WorkspaceRoots.Organizations organizations;
    private final ScmPlaces places;
    private final ReviewedDiff diffs;
    private final ScmItemTransactions transactions;
    private final ScmLinks links;
    private final IntegrationManifestRegistry manifests;

    private ToolWorkRows rows(ItemRef item) {
        return tools.stream()
                .filter(rows -> rows.tool().name().equals(item.sourceTool()))
                .findFirst()
                .orElseThrow(ScmWorkDetail::unavailable);
    }

    private List<TeamRefDTO> requestedTeams(
            ToolWorkRows rows, ItemRef item, long accountId, long connection, long provider, ScmReferences.Page page) {
        var links = organizations.organizationOf(item.workspaceId(), connection).stream()
                .toList();
        var visible = places.namedOnWork(item.workspaceId(), accountId).getOrDefault(connection, Set.of());
        return rows.requestedTeams(selections.rowId(item), links).stream()
                .filter(request -> visible.contains(request.id()))
                .map(request -> new TeamRefDTO(
                        request.id(),
                        page.team(provider, request.id(), request.name(), request.slug()),
                        request.requestedAt(),
                        user(page, provider, request.requestedBy())))
                .toList();
    }

    private static @Nullable UserInfoDTO user(ScmReferences.Page page, long provider, @Nullable Account account) {
        return account == null
                ? null
                : new UserInfoDTO(
                        account.id(),
                        account.login(),
                        page.person(
                                provider,
                                account.id(),
                                account.login(),
                                account.name(),
                                account.avatar(),
                                account.url()));
    }

    private static List<ReviewerDTO> reviewers(
            ScmReferences.Page page, long provider, List<ToolWorkRows.Reviewer> reviewers) {
        return reviewers.stream()
                .map(reviewer -> new ReviewerDTO(
                        Objects.requireNonNull(user(page, provider, reviewer.account())),
                        ReviewerDTO.ReviewerState.valueOf(reviewer.standing().name()),
                        reviewer.requestedAt(),
                        user(page, provider, reviewer.requestedBy())))
                .sorted(LISTED)
                .toList();
    }

    private Optional<ScmManifest> manifest(ItemRef item) {
        return Optional.ofNullable(item.sourceTool())
                .flatMap(tool -> ScmManifest.find(manifests, IntegrationKind.fromName(tool)));
    }

    public record Read(
            WorkItemDTO work,
            @Nullable String body,
            List<LabelInfoDTO> labels,
            @Nullable String sourceBranch,
            @Nullable String targetBranch,
            List<SourceOccurrenceDTO> history,
            boolean earlier,
            @Nullable WorkCheckRunsDTO checkRuns,
            @Nullable Integer changedFiles,
            @Nullable Integer additions,
            @Nullable Integer deletions,
            @Nullable String headSha,
            @Nullable String commitUrl,
            @Nullable String pipelineUrl,
            @Nullable WorkTestReportDTO testReport,
            WorkDiscussionsDTO discussions,
            @Nullable WorkChangesDTO changes,
            @Nullable WorkCommitsDTO commits,
            List<UserInfoDTO> assignees,
            @Nullable Instant closedAt,
            @Nullable UserInfoDTO closedBy,
            @Nullable Merge merge,
            @Nullable WorkMilestoneDTO milestone) {}

    /** The stored merge facts of a pull request. Each tool's reader names them in the words of its tool. */
    public record Merge(
            @Nullable Instant mergedAt,
            @Nullable UserInfoDTO mergedBy,
            @Nullable String mergeCommitSha,
            @Nullable String mergeCommitUrl,
            @Nullable Boolean mergeable,
            @Nullable String mergeStatus) {}

    /** The commits and files of the mirror, with the base that they were read against. */
    private record Mirror(@Nullable String base, ReviewedDiff.Current current) {}

    /**
     * Reads the mirror before the snapshot: a read of the mirror waits while a fetch writes it, and a page that waits
     * must hold no connection of the pool.
     */
    public Optional<Read> read(ItemRef item, long accountId, Visible reference, @Nullable String revision) {
        var mirror = mirror(item, accountId, reference, revision);
        return transactions.snapshot(() -> read(item, accountId, reference, revision, mirror));
    }

    private @Nullable Mirror mirror(ItemRef item, long accountId, Visible reference, @Nullable String revision) {
        var source = selections.selectedRow(item).orElse(null);
        if (!diffs.isEnabled()
                || revision == null
                || source == null
                || !item.kind().isChange()) return null;
        var row = rows(item).work(item.workspaceId(), item.kind(), source).orElse(null);
        if (row == null || !revision.equals(row.sha())) return null;
        var current = diffs.current(item, accountId, reference, row.repositoryId(), row.baseSha(), revision);
        return current == null ? null : new Mirror(row.baseSha(), current);
    }

    private record Selected(
            long source,
            long connection,
            ToolWorkRows rows,
            ToolWorkRows.Work row,
            ScmReferences.Page page,
            Visible repo,
            boolean files) {}

    private Optional<Selected> selected(ItemRef item, long accountId, Visible reference, @Nullable String revision) {
        boolean pull = item.kind().isChange();
        if (!pull && !item.kind().isIssue()) return Optional.empty();
        var source = selections.selectedRow(item).orElse(null);
        var connection = item.connectionId();
        var current =
                items.preview(item.workspaceId(), accountId, List.of(item)).get(item.itemId());
        if (source == null
                || connection == null
                || current == null
                || !reference.id().equals(source.toString())
                || !reference.equals(current.reference())
                || !Objects.equals(revision, current.revision())) throw unavailable();
        var rows = rows(item);
        var row = rows.work(item.workspaceId(), item.kind(), source).orElseThrow(ScmWorkDetail::unavailable);
        var page = references.page(item.workspaceId()).onConnection(connection);
        var place = page.repository(row.serverId(), row.repositoryId(), row.path(), row.url());
        if (!(place instanceof Visible repo) || !repo.asPlace().equals(reference.place())) throw unavailable();
        return Optional.of(new Selected(
                source,
                connection,
                rows,
                row,
                page,
                repo,
                revision != null
                        || manifest(item)
                                .map(ScmManifest::repositoryGrantCoversAllFeatures)
                                .orElse(false)));
    }

    public Optional<HistoryPage> history(
            ItemRef item, long accountId, Visible reference, @Nullable String revision, Page position) {
        return transactions.snapshot(() -> selected(item, accountId, reference, revision)
                .map(selection -> history(selection, item, reference, position)));
    }

    private HistoryPage history(Selected selection, ItemRef item, Visible reference, Page position) {
        var rows = selection.rows();
        long source = selection.source();
        var row = selection.row();
        var page = selection.page();
        boolean files = selection.files();
        var events = rows.happened().history(item.kind(), source, position.offset(), position.limit() + 1);
        var history = events.stream()
                .limit(position.limit())
                .map(event -> {
                    var actor = user(page, row.serverId(), event.actor());
                    return new SourceOccurrenceDTO(
                            event.kind(),
                            event.at(),
                            actor != null && actor.reference() instanceof Visible visible ? visible : null,
                            event.body(),
                            !files || event.path() == null ? null : plain(event.path()),
                            files ? event.line() : null,
                            event.threadId(),
                            event.decision(),
                            links.comment(reference, event.url()),
                            event.id());
                })
                .toList();
        return new HistoryPage(history, events.size() > position.limit());
    }

    private Optional<Read> read(
            ItemRef item, long accountId, Visible reference, @Nullable String revision, @Nullable Mirror before) {
        var selected = selected(item, accountId, reference, revision);
        if (selected.isEmpty()) return Optional.empty();
        var selection = selected.get();
        var row = selection.row();
        long source = selection.source();
        var rows = selection.rows();
        var page = selection.page();
        boolean pull = item.kind().isChange();
        var repo = selection.repo();
        long connection = selection.connection();
        var repository = new RepositoryInfoDTO(row.repositoryId(), repo, null);
        var people = rows.people(item.kind(), source).stream()
                .collect(Collectors.groupingBy(
                        ToolWorkRows.Involved::role,
                        Collectors.mapping(
                                person -> Objects.requireNonNull(user(page, row.serverId(), person.account())),
                                Collectors.toList())));
        // Where files require a separate grant, preview supplies a revision only to a reader of the files.
        boolean files = selection.files();
        var work = new WorkItemDTO(
                source,
                pull ? WorkItemDTO.WorkItemType.PULL_REQUEST : WorkItemDTO.WorkItemType.ISSUE,
                StoredWork.State.valueOf(row.state()),
                Boolean.TRUE.equals(row.draft()),
                row.decision(),
                // The checks belong to the code.
                files ? row.currentChecks() : null,
                repository,
                first(people.get(ToolWorkRows.Role.AUTHOR)),
                row.createdAt(),
                row.updatedAt(),
                pull
                        ? reviewers(
                                page,
                                row.serverId(),
                                rows.reviewers(List.of(source)).getOrDefault(source, List.of()))
                        : null,
                pull ? requestedTeams(rows, item, accountId, connection, row.serverId(), page) : null,
                reference);
        var labels = rows.labels(item.kind(), List.of(source)).getOrDefault(source, List.of()).stream()
                .map(tag -> LabelInfoDTO.of(tag.id(), tag.name(), tag.color(), repository))
                .toList();
        var history = history(selection, item, reference, FIRST);
        String pipelineUrl = files ? pipeline(row, reference) : null;
        var mirror = before != null
                        && files
                        && pull
                        && Objects.equals(revision, row.sha())
                        && Objects.equals(before.base(), row.baseSha())
                ? before.current()
                : null;
        return Optional.of(new Read(
                work,
                row.body(),
                labels,
                files ? row.head() : null,
                files ? row.base() : null,
                history.events(),
                history.earlier(),
                files ? checks(row, reference) : null,
                files ? row.changedFiles() : null,
                files ? row.additions() : null,
                files ? row.deletions() : null,
                files ? row.sha() : null,
                files ? links.commit(reference, row.sha()) : null,
                pipelineUrl,
                pipelineUrl != null && revision != null && revision.equals(row.sha()) ? report(row) : null,
                pull && files
                        ? ReviewDiscussions.read(
                                rows.happened().replies(source, FIRST.limit() + 1),
                                page,
                                row.serverId(),
                                links,
                                reference,
                                FIRST.limit())
                        : new WorkDiscussionsDTO(false, List.of()),
                mirror == null ? null : mirror.changes(),
                pull && files ? commits(rows, source, row, page, reference, mirror) : null,
                people.getOrDefault(ToolWorkRows.Role.ASSIGNEE, List.of()),
                work.state() == StoredWork.State.OPEN ? null : row.closedAt(),
                first(people.get(ToolWorkRows.Role.CLOSED_BY)),
                pull
                        ? new Merge(
                                row.mergedAt(),
                                first(people.get(ToolWorkRows.Role.MERGED_BY)),
                                files && row.mergedAt() != null ? row.mergeCommitSha() : null,
                                files && row.mergedAt() != null ? links.commit(reference, row.mergeCommitSha()) : null,
                                row.mergeable(),
                                row.mergeStatus())
                        : null,
                row.milestone() == null || row.milestoneState() == null
                        ? null
                        : new WorkMilestoneDTO(
                                plain(row.milestone()),
                                row.milestoneState(),
                                row.milestoneDueOn(),
                                links.milestone(reference, row.milestoneUrl()))));
    }

    private static @Nullable UserInfoDTO first(@Nullable List<UserInfoDTO> people) {
        return people == null ? null : people.getFirst();
    }

    /** The mirror lists the commits of the current head. Without it only the count of the tool is known. */
    private WorkCommitsDTO commits(
            ToolWorkRows rows,
            long source,
            ToolWorkRows.Work row,
            ScmReferences.Page page,
            Visible reference,
            ReviewedDiff.@Nullable Current mirror) {
        if (mirror == null || mirror.commits().isEmpty())
            return new WorkCommitsDTO(
                    mirror != null && mirror.totalCommits() != null ? mirror.totalCommits() : row.commits(),
                    List.of(),
                    mirror == null
                            ? !Integer.valueOf(0).equals(row.commits())
                            : !Integer.valueOf(0).equals(mirror.totalCommits()));
        var authors =
                rows
                        .commitAuthors(
                                source,
                                mirror.commits().stream()
                                        .map(ReviewedDiff.CommitLine::sha)
                                        .toList())
                        .stream()
                        .collect(Collectors.toMap(ToolWorkRows.CommitAuthor::sha, author -> author));
        if (authors.values().stream().anyMatch(ToolWorkRows.CommitAuthor::erased))
            return new WorkCommitsDTO(mirror.totalCommits(), List.of(), true);
        var commits = mirror.commits().stream()
                .map(commit -> {
                    var author = authors.get(commit.sha());
                    return new WorkCommitsDTO.WorkCommitDTO(
                            commit.sha(),
                            commit.title(),
                            commit.authoredAt(),
                            author == null ? null : user(page, row.serverId(), author.account()),
                            links.commit(reference, commit.sha()));
                })
                .toList();
        return new WorkCommitsDTO(
                mirror.totalCommits(),
                commits,
                mirror.totalCommits() == null || mirror.totalCommits() > commits.size());
    }

    private static @Nullable WorkTestReportDTO report(ToolWorkRows.Work row) {
        var pipeline = row.pipeline();
        if (pipeline == null || pipeline.testReport() == null) return null;
        var report = pipeline.testReport();
        var counts = report.counts();
        return new WorkTestReportDTO(
                pipeline.sha(),
                counts.total(),
                counts.passed(),
                counts.failed(),
                counts.skipped(),
                counts.errors(),
                report.partial(),
                report.suites().stream()
                        .map(suite -> {
                            var values = suite.counts();
                            return new WorkTestSuiteDTO(
                                    plain(suite.name()),
                                    values.total(),
                                    values.passed(),
                                    values.failed(),
                                    values.skipped(),
                                    values.errors());
                        })
                        .toList());
    }

    private @Nullable String pipeline(ToolWorkRows.Work row, Visible reference) {
        var pipeline = row.pipeline();
        if (pipeline == null
                || row.sha() == null
                || !row.sha().equals(row.checked())
                || !row.sha().equals(pipeline.sha())
                || row.checksAt() == null) return null;
        return links.pipeline(reference, pipeline.path());
    }

    private @Nullable WorkCheckRunsDTO checks(ToolWorkRows.Work row, Visible reference) {
        var pipeline = row.pipeline();
        if (pipeline != null && row.checksAt() != null && pipeline(row, reference) != null) {
            return new WorkCheckRunsDTO(
                    pipeline.sha(),
                    row.checksAt(),
                    pipeline.complete(),
                    pipeline.jobs().stream()
                            .map(job -> new WorkCheckRunsDTO.WorkCheckRunDTO(
                                    plain(job.name()),
                                    job.stage() == null ? null : plain(job.stage()),
                                    job.status(),
                                    job.finishedAt() != null,
                                    job.startedAt(),
                                    job.finishedAt(),
                                    links.pipeline(reference, job.path())))
                            .toList());
        }
        var runs = row.runs();
        if (runs == null
                || row.sha() == null
                || !row.sha().equals(row.checked())
                || !row.sha().equals(runs.sha())
                || runs.observedAt() == null) return null;
        return new WorkCheckRunsDTO(
                row.sha(),
                runs.observedAt(),
                runs.complete(),
                runs.runs().stream()
                        .map(run -> new WorkCheckRunsDTO.WorkCheckRunDTO(
                                plain(run.name()),
                                run.group() == null ? null : plain(run.group()),
                                plain(run.state()),
                                run.finished(),
                                run.startedAt(),
                                run.finishedAt(),
                                links.check(reference, run.url())))
                        .toList());
    }

    private static EntityNotFoundException unavailable() {
        return new EntityNotFoundException("This work is unavailable.");
    }
}
