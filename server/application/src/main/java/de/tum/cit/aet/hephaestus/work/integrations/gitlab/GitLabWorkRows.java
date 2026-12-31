package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.result.Standing;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.GitLabGeneralWords;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.Reviewer;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.milestone.GitLabMilestone;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ToolWorkHistory;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ToolWorkRows;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** What GitLab's own rows say of its issues and merge requests. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitLabWorkRows implements ToolWorkRows, ToolWorkHistory {
    private final GitLabWorkRowsRepository rows;
    private final GitLabStoredWork stored;

    @Override
    public IntegrationKind tool() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public ToolWorkHistory happened() {
        return this;
    }

    @Override
    public Optional<Work> work(ItemKind kind, long sourceId) {
        return kind.equals(ScmItemEvents.PULL_REQUEST)
                ? rows.findChange(sourceId).map(this::work)
                : rows.findIssue(sourceId).map(GitLabWorkRows::work);
    }

    private static Work work(GitLabIssue issue) {
        var project = issue.getProject();
        var milestone = milestone(issue.getMilestone());
        return new Work(
                project.getId(),
                project.getProviderId(),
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

    private Work work(MergeRequest change) {
        var project = change.getProject();
        var milestone = milestone(change.getMilestone());
        // Until a merge request was read whole, its zeros are not known.
        Integer commits = change.getCommits();
        boolean counted = change.getReadWholeAt() != null || (commits != null && commits > 0);
        return new Work(
                project.getId(),
                project.getProviderId(),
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
                change.isDraft(),
                stored.decision(change),
                change.getSourceBranch(),
                change.getTargetBranch(),
                change.getHeadSha(),
                change.getBaseSha(),
                change.getHeadPipelineSha(),
                GitLabGeneralWords.checks(change.getHeadPipelineSha(), change.getHeadPipelineStatus()),
                null,
                change.getHeadPipeline(),
                change.getHeadPipelineObservedAt(),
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

    @Override
    public List<Event> history(ItemKind kind, long sourceId, int maximum) {
        return rows.history(type(kind), List.of(sourceId), maximum).stream()
                .map(row -> new Event(
                        row.id(),
                        row.kind(),
                        row.at(),
                        account(row.actorId(), row.login(), row.name(), row.avatar(), row.profile()),
                        row.body(),
                        row.path(),
                        row.line(),
                        row.threadId(),
                        row.decision(),
                        row.url()))
                .toList();
    }

    @Override
    public List<Reply> replies(long sourceId, int maximum) {
        return rows.replies(sourceId, maximum).stream()
                .map(row -> new Reply(
                        row.threadId(),
                        row.resolved(),
                        row.outdated(),
                        row.id(),
                        row.at(),
                        row.body(),
                        row.url(),
                        new Account(row.authorId(), row.login(), row.name(), row.avatar(), row.profile()),
                        row.root(),
                        row.path(),
                        row.side(),
                        null,
                        row.sha(),
                        row.line(),
                        null,
                        null,
                        null,
                        null))
                .toList();
    }

    private static String type(ItemKind kind) {
        return kind.equals(ScmItemEvents.PULL_REQUEST) ? "PULL_REQUEST" : "ISSUE";
    }

    private static @Nullable Account account(
            @Nullable Long id,
            @Nullable String login,
            @Nullable String name,
            @Nullable String avatar,
            @Nullable String url) {
        return id == null || login == null ? null : new Account(id, login, name, avatar, url);
    }
}
