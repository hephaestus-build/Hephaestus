package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toList;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ToolWorkHistory;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ToolWorkRows;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubWorkRowsRepository.AccountRow;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubWorkRowsRepository.AskedByRow;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubWorkRowsRepository.LabelRow;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubWorkRowsRepository.ReviewerRow;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** What the tables of GitHub say of an issue or a pull request, for its page. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitHubWorkRows implements ToolWorkRows {
    private final GitHubWorkRowsRepository rows;
    private final IssueRepository issues;
    private final PullRequestRepository pullRequests;
    private final GitHubWorkHistory happened;

    @Override
    public IntegrationKind tool() {
        return IntegrationKind.GITHUB;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Work> work(long workspaceId, ItemKind kind, long sourceId) {
        if (!rows.isShown(type(kind), sourceId)) return Optional.empty();
        return isChange(kind)
                ? pullRequests
                        .findStored(sourceId)
                        .map(pull -> work(
                                pull,
                                pull,
                                pullRequests
                                        .findHeadCheckRuns(workspaceId, sourceId)
                                        .orElse(null)))
                : issues.findStored(sourceId).map(issue -> work(issue, null, null));
    }

    static Work work(GitHubWork work, @Nullable PullRequest pull, @Nullable HeadCheckRuns runs) {
        var repository = work.getRepository();
        var milestone =
                work.getMilestone() == null || work.getMilestone().isAuthoredTextErased() ? null : work.getMilestone();
        return new Work(
                Objects.requireNonNull(repository.getId()),
                Objects.requireNonNull(repository.getServerId()),
                repository.getNameWithOwner(),
                repository.getHtmlUrl(),
                work.getState().name(),
                work.getBody(),
                work.getCreatedAt(),
                work.getUpdatedAt(),
                pull == null ? null : pull.getDraft(),
                pull == null ? null : pull.getReviewDecision(),
                pull == null ? null : pull.getHeadRefName(),
                pull == null ? null : pull.getBaseRefName(),
                pull == null ? null : pull.getHeadRefOid(),
                pull == null ? null : pull.getBaseRefOid(),
                pull == null ? null : pull.getHeadCheckSha(),
                pull == null ? null : pull.getHeadCheckState(),
                runs,
                null,
                pull == null ? null : pull.getHeadCheckObservedAt(),
                pull != null && pull.countsKnown() ? pull.getChangedFiles() : null,
                pull != null && pull.countsKnown() ? pull.getAdditions() : null,
                pull != null && pull.countsKnown() ? pull.getDeletions() : null,
                pull != null && pull.countsKnown() ? pull.getCommits() : null,
                work.getClosedAt(),
                pull == null ? null : pull.getMergedAt(),
                pull == null ? null : pull.getMergeCommitSha(),
                pull == null ? null : pull.getMergeable(),
                pull == null || pull.getMergeStateStatus() == null
                        ? null
                        : pull.getMergeStateStatus().name(),
                milestone == null ? null : milestone.getTitle(),
                milestone == null ? null : milestone.getHtmlUrl(),
                milestone == null || milestone.getState() == null
                        ? null
                        : milestone.getState().name(),
                milestone == null ? null : milestone.getDueOn());
    }

    @Override
    public List<Involved> people(ItemKind kind, long sourceId) {
        return rows.people(type(kind), sourceId).stream()
                .map(row -> new Involved(Role.valueOf(row.getRole()), account(row)))
                .toList();
    }

    @Override
    public Map<Long, List<Label>> labels(ItemKind kind, Collection<Long> sourceIds) {
        if (sourceIds.isEmpty()) return Map.of();
        var labels = isChange(kind) ? rows.changeLabels(sourceIds) : rows.issueLabels(sourceIds);
        return labels.stream()
                .collect(groupingBy(
                        LabelRow::getWorkId,
                        mapping(row -> new Label(row.getId(), row.getName(), row.getColor()), toList())));
    }

    @Override
    public Map<Long, List<Reviewer>> reviewers(Collection<Long> sourceIds) {
        if (sourceIds.isEmpty()) return Map.of();
        return rows.reviewers(sourceIds).stream()
                .collect(groupingBy(
                        ReviewerRow::getWorkId,
                        mapping(
                                row -> new Reviewer(
                                        account(row),
                                        Standing.valueOf(row.getStanding()),
                                        row.getRequestedAt(),
                                        askedBy(row)),
                                toList())));
    }

    @Override
    public List<TeamRequest> requestedTeams(long sourceId, Collection<Long> organizations) {
        if (organizations.isEmpty()) return List.of();
        return rows.requestedTeams(sourceId, organizations).stream()
                .map(row ->
                        new TeamRequest(row.getId(), row.getName(), row.getSlug(), row.getRequestedAt(), askedBy(row)))
                .toList();
    }

    @Override
    public List<CommitAuthor> commitAuthors(long sourceId, Collection<String> shas) {
        if (shas.isEmpty()) return List.of();
        return rows.commitAuthors(sourceId, shas).stream()
                .map(row -> new CommitAuthor(row.getSha(), row.getErased(), accountOrNone(row)))
                .toList();
    }

    @Override
    public ToolWorkHistory happened() {
        return happened;
    }

    private static boolean isChange(ItemKind kind) {
        return kind.equals(ScmItemEvents.PULL_REQUEST);
    }

    static String type(ItemKind kind) {
        return isChange(kind) ? "PULL_REQUEST" : "ISSUE";
    }

    static Account account(AccountRow row) {
        return Objects.requireNonNull(accountOrNone(row));
    }

    static @Nullable Account accountOrNone(AccountRow row) {
        return account(row.getUserId(), row.getLogin(), row.getUserName(), row.getAvatarUrl(), row.getProfile());
    }

    private static @Nullable Account askedBy(AskedByRow row) {
        return account(row.getById(), row.getByLogin(), row.getByName(), row.getByAvatar(), row.getByProfile());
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
