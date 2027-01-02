package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ToolWorkHistory;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ToolWorkRows;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.GitLabGeneralWords;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.HeadPipeline;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.GitLabMilestone;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** What GitLab's own rows say of its issues and merge requests. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitLabWorkRows implements ToolWorkRows {
    private final GitLabWorkRowsRepository rows;
    private final MergeRequestRepository mergeRequests;
    private final GitLabStoredWork stored;
    private final GitLabWorkHistory happened;

    @Override
    public IntegrationKind tool() {
        return IntegrationKind.GITLAB;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Work> work(long workspaceId, ItemKind kind, long sourceId) {
        return kind.equals(ScmItemEvents.MERGE_REQUEST)
                ? rows.findChange(sourceId)
                        .map(change -> work(
                                change,
                                mergeRequests
                                        .findHeadPipeline(workspaceId, sourceId)
                                        .orElse(null)))
                : rows.findIssue(sourceId).map(GitLabWorkRows::work);
    }

    static Work work(GitLabIssue issue) {
        var project = issue.getProject();
        var milestone = milestone(issue.getMilestone());
        return new Work(
                project.getId(),
                project.getServerId(),
                project.getPathWithNamespace(),
                project.getWebUrl(),
                issue.getState() == GitLabIssue.State.CLOSED ? "CLOSED" : "OPEN",
                issue.getDescription(),
                issue.getCreatedAt(),
                issue.getUpdatedAt(),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                issue.getClosedAt(),
                null,
                null,
                null,
                null,
                milestone == null ? null : milestone.getTitle(),
                milestone == null ? null : milestone.getWebUrl(),
                milestone == null ? null : state(milestone),
                milestone == null ? null : milestone.getDueOn());
    }

    /** A merge request for a list, which does not show the jobs of its pipeline. */
    Work listed(MergeRequest change) {
        var sha = change.getHeadPipelineSha();
        return work(
                change,
                sha == null
                        ? null
                        : new HeadPipeline(
                                sha, change.getHeadPipelineStatus(), change.getHeadPipelineObservedAt(), null));
    }

    private Work work(MergeRequest change, @Nullable HeadPipeline pipeline) {
        var project = change.getProject();
        var milestone = milestone(change.getMilestone());
        // Until a merge request was read whole, its zeros are not known.
        Integer commits = change.getCommits();
        boolean counted = change.getReadWholeAt() != null || (commits != null && commits > 0);
        return new Work(
                project.getId(),
                project.getServerId(),
                project.getPathWithNamespace(),
                project.getWebUrl(),
                switch (Objects.requireNonNull(change.getState())) {
                    case OPENED, LOCKED -> "OPEN";
                    case CLOSED -> "CLOSED";
                    case MERGED -> "MERGED";
                },
                change.getDescription(),
                change.getCreatedAt(),
                change.getUpdatedAt(),
                change.getDraft(),
                stored.decision(change),
                change.getSourceBranch(),
                change.getTargetBranch(),
                change.getHeadSha(),
                change.getBaseSha(),
                pipeline == null ? null : pipeline.sha(),
                pipeline == null ? null : GitLabGeneralWords.checks(pipeline.sha(), pipeline.status()),
                null,
                pipeline == null ? null : pipeline.details(),
                pipeline == null ? null : pipeline.observedAt(),
                counted ? change.getChangedFiles() : null,
                counted ? change.getAdditions() : null,
                counted ? change.getDeletions() : null,
                counted ? commits : null,
                change.getClosedAt(),
                change.getMergedAt(),
                change.getMergeCommitSha(),
                null,
                change.getDetailedMergeStatus(),
                milestone == null ? null : milestone.getTitle(),
                milestone == null ? null : milestone.getWebUrl(),
                milestone == null ? null : state(milestone),
                milestone == null ? null : milestone.getDueOn());
    }

    private static @Nullable GitLabMilestone milestone(@Nullable GitLabMilestone milestone) {
        return milestone == null || milestone.isAuthoredTextErased() ? null : milestone;
    }

    private static @Nullable String state(GitLabMilestone milestone) {
        return switch (milestone.getState()) {
            case ACTIVE -> "OPEN";
            case CLOSED -> "CLOSED";
            case null -> null;
        };
    }

    @Override
    public List<Involved> people(ItemKind kind, long sourceId) {
        return rows.people(type(kind), List.of(sourceId)).stream()
                .map(row -> new Involved(
                        Role.valueOf(row.role()),
                        new Account(row.id(), row.login(), row.name(), row.avatar(), row.url())))
                .toList();
    }

    @Override
    public Map<Long, List<Label>> labels(ItemKind kind, Collection<Long> sourceIds) {
        if (sourceIds.isEmpty()) return Map.of();
        return rows.labels(type(kind), sourceIds).stream()
                .collect(Collectors.groupingBy(
                        GitLabWorkRowsRepository.LabelRow::sourceId,
                        Collectors.mapping(row -> new Label(row.id(), row.name(), row.color()), Collectors.toList())));
    }

    @Override
    public Map<Long, List<Reviewer>> reviewers(Collection<Long> sourceIds) {
        if (sourceIds.isEmpty()) return Map.of();
        return rows.reviewers(sourceIds).stream()
                .collect(Collectors.groupingBy(
                        GitLabWorkRowsRepository.ReviewerRow::sourceId,
                        Collectors.mapping(
                                row -> new Reviewer(
                                        new Account(row.id(), row.login(), row.name(), row.avatar(), row.url()),
                                        Standing.valueOf(row.standing()),
                                        row.requestedAt(),
                                        account(row.byId(), row.byLogin(), row.byName(), row.byAvatar(), row.byUrl())),
                                Collectors.toList())));
    }

    /** GitLab asks people for a review, never a group. */
    @Override
    public List<TeamRequest> requestedTeams(long sourceId, Collection<Long> organizations) {
        return List.of();
    }

    @Override
    public List<CommitAuthor> commitAuthors(long sourceId, Collection<String> shas) {
        if (shas.isEmpty()) return List.of();
        return rows.commitAuthors(sourceId, shas).stream()
                .map(row -> new CommitAuthor(
                        row.sha(), row.erased(), account(row.id(), row.login(), row.name(), row.avatar(), row.url())))
                .toList();
    }

    static String type(ItemKind kind) {
        return kind.equals(ScmItemEvents.MERGE_REQUEST) ? "PULL_REQUEST" : "ISSUE";
    }

    @Override
    public ToolWorkHistory happened() {
        return happened;
    }

    static @Nullable Account account(
            @Nullable Long id,
            @Nullable String login,
            @Nullable String name,
            @Nullable String avatar,
            @Nullable String url) {
        return id == null || login == null ? null : new Account(id, login, name, avatar, url);
    }
}
