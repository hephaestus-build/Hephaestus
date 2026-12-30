package de.tum.cit.aet.hephaestus.work.activity.overview;

import static de.tum.cit.aet.hephaestus.work.spi.EvidenceReader.plain;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.activity.ActivityEventType;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ReviewerDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.TeamRefDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkItemDTO;
import de.tum.cit.aet.hephaestus.work.provider.scm.ReviewedDiff;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemReferences;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmLinks;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmManifest;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelInfoDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryInfoDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserInfoDTO;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.SourceOccurrenceDTO;
import de.tum.cit.aet.hephaestus.work.spi.WorkChangesDTO;
import de.tum.cit.aet.hephaestus.work.spi.WorkCheckRunsDTO;
import de.tum.cit.aet.hephaestus.work.spi.WorkDiscussionsDTO;
import de.tum.cit.aet.hephaestus.work.spi.WorkTestReportDTO;
import de.tum.cit.aet.hephaestus.work.spi.WorkTestSuiteDTO;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmWorkDetail {
    private static final int LIMIT = 100;
    private final ScmItemReferences items;
    private final ScmReferences references;
    private final ScmWorkDetailRepository rows;
    private final ReviewedDiff diffs;
    private final ScmLinks links;
    private final IntegrationManifestRegistry manifests;

    private List<TeamRefDTO> requestedTeams(ItemRef item, long connection, long provider, ScmReferences.Page page) {
        return rows.requestedTeams(item.workspaceId(), item.itemId(), connection, provider).stream()
                .map(request -> new TeamRefDTO(
                        request.id(),
                        page.team(provider, request.id(), request.name(), request.slug()),
                        request.at(),
                        request.askerId() == null || request.login() == null
                                ? null
                                : new UserInfoDTO(
                                        request.askerId(),
                                        request.login(),
                                        page.person(
                                                provider,
                                                request.askerId(),
                                                request.login(),
                                                request.askerName(),
                                                request.avatar(),
                                                request.profile()))))
                .toList();
    }

    private boolean keepsReviewersListed(ItemRef item) {
        return item.sourceTool() != null
                && ScmManifest.find(manifests, IntegrationKind.fromName(item.sourceTool()))
                        .map(ScmManifest::keepsReviewersListed)
                        .orElse(false);
    }

    public record Summary(@Nullable Integer approvalCount, List<LabelInfoDTO> labels) {}

    /** Use the detail queries on the exact set of imports that still admit the page. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<Long, Summary> summaries(long workspaceId, long accountId, Map<ItemRef, WorkItemDTO> roots) {
        var current = items.preview(workspaceId, accountId, roots.keySet());
        var admitted = roots.keySet().stream()
                .filter(item -> {
                    var preview = current.get(item.itemId());
                    var work = Objects.requireNonNull(roots.get(item));
                    return preview != null
                            && item.connectionId() != null
                            && work.id().equals(item.sourceId())
                            && preview.reference().equals(work.reference())
                            && work.reference() instanceof Visible;
                })
                .toList();
        if (admitted.isEmpty()) return Map.of();
        var ids = admitted.stream().map(ItemRef::itemId).toList();
        var connections =
                admitted.stream().map(ItemRef::connectionId).distinct().toList();
        var labels = rows.labels(workspaceId, ids, connections).stream()
                .collect(Collectors.groupingBy(ScmWorkDetailRepository.Tag::itemId));
        var reviews = rows.reviews(workspaceId, ids, connections, User.Type.USER).stream()
                .collect(Collectors.groupingBy(WorkItemQueryRepository.StandingReview::getPullRequestId));
        var requests = rows.requests(workspaceId, ids, connections, User.Type.USER).stream()
                .collect(Collectors.groupingBy(WorkItemQueryRepository.ReviewRequest::getPullRequestId));
        var result = new HashMap<Long, Summary>();
        var page = references.page(workspaceId);
        for (var item : admitted) {
            var work = Objects.requireNonNull(roots.get(item));
            var tags = labels.getOrDefault(item.itemId(), List.of()).stream()
                    .map(tag -> LabelInfoDTO.of(tag.id(), tag.name(), tag.color(), work.repository(), false))
                    .toList();
            Integer approvals = null;
            if (work.type() == WorkItemDTO.WorkItemType.PULL_REQUEST) {
                var reviewers = OpenWorkService.reviewersOf(
                        page.onConnection(Objects.requireNonNull(item.connectionId())),
                        null,
                        reviews.getOrDefault(work.id(), List.of()),
                        requests.getOrDefault(work.id(), List.of()),
                        keepsReviewersListed(item));
                approvals = Math.toIntExact(reviewers.stream()
                        .filter(reviewer -> reviewer.state() == ReviewerDTO.ReviewerState.APPROVED)
                        .count());
            }
            result.put(item.itemId(), new Summary(approvals, tags));
        }
        return result;
    }

    public record Read(
            WorkItemDTO work,
            @Nullable String body,
            List<LabelInfoDTO> labels,
            @Nullable String sourceBranch,
            @Nullable String targetBranch,
            List<SourceOccurrenceDTO> history,
            int omitted,
            @Nullable WorkCheckRunsDTO checkRuns,
            @Nullable Integer changedFiles,
            @Nullable Integer additions,
            @Nullable Integer deletions,
            @Nullable String headSha,
            @Nullable String commitUrl,
            @Nullable String pipelineUrl,
            @Nullable WorkTestReportDTO testReport,
            WorkDiscussionsDTO discussions,
            @Nullable WorkChangesDTO changes) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<Read> read(ItemRef item, long accountId, Visible reference, @Nullable String revision) {
        boolean pull = item.kind().equals(ScmItemEvents.PULL_REQUEST);
        if (!pull && !item.kind().equals(ScmItemEvents.ISSUE)) return Optional.empty();
        var source = item.sourceId();
        var connection = item.connectionId();
        var current =
                items.preview(item.workspaceId(), accountId, List.of(item)).get(item.itemId());
        if (source == null
                || connection == null
                || current == null
                || !reference.id().equals(source.toString())
                || !reference.equals(current.reference())
                || !Objects.equals(revision, current.revision())) throw unavailable();
        var row = rows.work(item.workspaceId(), item.itemId(), connection, source)
                .orElseThrow(ScmWorkDetail::unavailable);
        var page = references.page(item.workspaceId()).onConnection(connection);
        var place = page.repository(row.providerId(), row.repositoryId(), row.path(), row.url());
        if (!(place instanceof Visible repo) || !repo.asPlace().equals(reference.place())) throw unavailable();
        var repository = new RepositoryInfoDTO(row.repositoryId(), repo, null, null, false);
        var author = row.authorId() == null || row.login() == null
                ? null
                : new UserInfoDTO(
                        row.authorId(),
                        row.login(),
                        page.person(
                                row.providerId(),
                                row.authorId(),
                                row.login(),
                                row.name(),
                                row.avatar(),
                                row.profile()));
        var work = new WorkItemDTO(
                source,
                pull ? WorkItemDTO.WorkItemType.PULL_REQUEST : WorkItemDTO.WorkItemType.ISSUE,
                row.state(),
                Boolean.TRUE.equals(row.draft()),
                row.decision(),
                row.currentChecks(),
                repository,
                author,
                row.createdAt(),
                row.updatedAt(),
                pull
                        ? OpenWorkService.reviewersOf(
                                page,
                                null,
                                rows.reviews(
                                        item.workspaceId(),
                                        List.of(item.itemId()),
                                        List.of(connection),
                                        User.Type.USER),
                                rows.requests(
                                        item.workspaceId(),
                                        List.of(item.itemId()),
                                        List.of(connection),
                                        User.Type.USER),
                                keepsReviewersListed(item))
                        : null,
                pull ? requestedTeams(item, connection, row.providerId(), page) : null,
                reference);
        var labels = rows.labels(item.workspaceId(), List.of(item.itemId()), List.of(connection)).stream()
                .map(tag -> LabelInfoDTO.of(tag.id(), tag.name(), tag.color(), repository, false))
                .toList();
        // Preview supplies a GitLab revision only to a reader of the repository files.
        boolean files = !IntegrationKind.GITLAB.name().equals(item.sourceTool()) || revision != null;
        var events = rows.history(
                item.workspaceId(), connection, source, row.providerId(), ActivityKind.storedEventTypes(), LIMIT);
        var history = events.stream()
                .map(event -> {
                    ProviderReference actor = event.actorId() == null || event.login() == null
                            ? null
                            : page.person(
                                    row.providerId(),
                                    event.actorId(),
                                    event.login(),
                                    event.name(),
                                    event.avatar(),
                                    event.profile());
                    var kind = ActivityKind.of(ActivityEventType.valueOf(event.kind()))
                            .orElseThrow();
                    return new SourceOccurrenceDTO(
                            kind.name(),
                            event.at(),
                            actor instanceof Visible visible ? visible : null,
                            event.body(),
                            !files || event.path() == null ? null : plain(event.path()),
                            files ? event.line() : null,
                            event.threadId(),
                            event.decision(),
                            links.comment(reference, event.url()));
                })
                .toList();
        int omitted = events.isEmpty() ? 0 : Math.toIntExact(events.getFirst().total() - events.size());
        String pipelineUrl = files ? pipeline(row, reference) : null;
        return Optional.of(new Read(
                work,
                row.body(),
                labels,
                files ? row.head() : null,
                files ? row.base() : null,
                history,
                omitted,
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
                                rows.replies(item.workspaceId(), connection, source, row.providerId(), LIMIT + 1),
                                page,
                                row.providerId(),
                                links,
                                reference,
                                LIMIT)
                        : new WorkDiscussionsDTO(false, List.of()),
                pull && revision != null && revision.equals(row.sha())
                        ? diffs.current(item, accountId, reference, row.repositoryId(), row.baseSha(), revision)
                        : null));
    }

    private static @Nullable WorkTestReportDTO report(ScmWorkDetailRepository.Work row) {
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

    private @Nullable String pipeline(ScmWorkDetailRepository.Work row, Visible reference) {
        var pipeline = row.pipeline();
        if (pipeline == null
                || row.sha() == null
                || !row.sha().equals(row.checked())
                || !row.sha().equals(pipeline.sha())
                || row.checksAt() == null) return null;
        return links.pipeline(reference, pipeline.path());
    }

    private @Nullable WorkCheckRunsDTO checks(ScmWorkDetailRepository.Work row, Visible reference) {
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
