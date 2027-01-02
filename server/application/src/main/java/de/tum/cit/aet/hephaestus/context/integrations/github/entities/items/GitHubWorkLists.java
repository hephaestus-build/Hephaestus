package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubWorkAnswers.GitHubIssueRowDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubWorkAnswers.GitHubPullRequestRowDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubWorkAnswers.GitHubWorkLabelDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.ToolWork;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.WorkReads;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The lists of GitHub: {@link WorkReads} decides what the reader may open, and the tables of GitHub add its facts. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
class GitHubWorkLists {
    private static final Map<String, String> ORGANIZATION = Map.of("organization", """
            place.id IN (SELECT own.id FROM github.repository own
              WHERE CAST(own.organization_id AS text)=ANY(CAST(:organization AS text[])))
            """);
    static final ToolWork CHANGES = work("github.pull_request", "pull_request");
    static final ToolWork ISSUES = work("github.issue", "issue");

    private final WorkReads reads;
    private final GitHubWorkRowsRepository stored;
    private final GitHubWorkRows facts;
    private final PullRequestRepository pullRequests;

    /** The names of labels and milestones are asked, as each repository has its own rows of them. */
    private static ToolWork work(String type, String table) {
        return new ToolWork(
                type,
                Set.of("repository", "team"),
                ORGANIZATION,
                Map.of("label", """
                EXISTS (SELECT 1 FROM github.%1$s_label tag JOIN github.label own ON own.id=tag.label_id
                  WHERE tag.%1$s_id=w.id AND own.name=ANY(CAST(:label AS text[])))
                """.formatted(table), "milestone", """
                EXISTS (SELECT 1 FROM github.%s held JOIN github.milestone own ON own.id=held.milestone_id
                  WHERE held.id=w.id AND NOT own.authored_text_erased
                    AND own.title=ANY(CAST(:milestone AS text[])))
                """.formatted(table)));
    }

    public CursorPageDTO<GitHubPullRequestRowDTO> changes(
            long workspaceId, PersonAct act, Map<String, List<String>> parameters, ToolWork.Paging paging) {
        var page = reads.list(workspaceId, act, CHANGES, parameters, paging);
        var ids = ids(page);
        if (ids.isEmpty()) return new CursorPageDTO<>(List.of(), page.next());
        var found = stored.findListedChanges(workspaceId, new ItemKind(ItemKind.GITHUB_PULL_REQUEST), ids).stream()
                .collect(Collectors.toMap(change -> Objects.requireNonNull(change.getId()), Function.identity()));
        var labels = facts.labels(ScmItemEvents.PULL_REQUEST, ids);
        var runs = pullRequests.findHeadCheckRuns(workspaceId, ids);
        return new CursorPageDTO<>(
                page.rows().stream()
                        .map(row -> {
                            // It was removed since the list was read.
                            var change = found.get(row.sourceId());
                            if (change == null) return null;
                            var own = GitHubWorkRows.work(change, change, runs.get(row.sourceId()));
                            return new GitHubPullRequestRowDTO(
                                    row.work(),
                                    Long.toString(own.repositoryId()),
                                    change.getNumber(),
                                    Boolean.TRUE.equals(own.draft()),
                                    GitHubWorkLabelDTO.of(labels.getOrDefault(row.sourceId(), List.of())),
                                    own.milestone(),
                                    row.files() ? own.head() : null,
                                    row.files() ? own.base() : null,
                                    row.files() ? own.currentChecks() : null,
                                    own.decision());
                        })
                        .filter(Objects::nonNull)
                        .toList(),
                page.next());
    }

    public CursorPageDTO<GitHubIssueRowDTO> issues(
            long workspaceId, PersonAct act, Map<String, List<String>> parameters, ToolWork.Paging paging) {
        var page = reads.list(workspaceId, act, ISSUES, parameters, paging);
        var ids = ids(page);
        if (ids.isEmpty()) return new CursorPageDTO<>(List.of(), page.next());
        var found = stored.findListedIssues(workspaceId, new ItemKind(ItemKind.GITHUB_ISSUE), ids).stream()
                .collect(Collectors.toMap(issue -> Objects.requireNonNull(issue.getId()), Function.identity()));
        var labels = facts.labels(ScmItemEvents.ISSUE, ids);
        return new CursorPageDTO<>(
                page.rows().stream()
                        .map(row -> {
                            var issue = found.get(row.sourceId());
                            if (issue == null) return null;
                            var own = GitHubWorkRows.work(issue, null, null);
                            return new GitHubIssueRowDTO(
                                    row.work(),
                                    Long.toString(own.repositoryId()),
                                    issue.getNumber(),
                                    GitHubWorkLabelDTO.of(labels.getOrDefault(row.sourceId(), List.of())),
                                    own.milestone());
                        })
                        .filter(Objects::nonNull)
                        .toList(),
                page.next());
    }

    public GitHubInsightsDTO insights(long workspaceId, PersonAct act, Map<String, List<String>> parameters) {
        var changes = reads.insights(workspaceId, act, CHANGES, "repository", parameters);
        var issues = reads.insights(workspaceId, act, ISSUES, "repository", parameters);
        var ids = new TreeSet<>(changes.places().keySet());
        ids.addAll(issues.places().keySet());
        return new GitHubInsightsDTO(
                changes.total(),
                issues.total(),
                changes.durations(),
                ids.stream()
                        .map(id -> new GitHubInsightsDTO.GitHubPlaceDTO(
                                id, changes.places().get(id), issues.places().get(id)))
                        .toList());
    }

    private static List<Long> ids(ToolWork.Page page) {
        return page.rows().stream().map(ToolWork.Row::sourceId).toList();
    }
}
