package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabWorkAnswers.GitLabIssueRowDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabWorkAnswers.GitLabMergeRequestRowDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabWorkAnswers.GitLabWorkLabelDTO;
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

/** The lists of GitLab: {@link WorkReads} decides what the reader may open, and the tables of GitLab add its facts. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
class GitLabWorkLists {
    static final ToolWork CHANGES = work(ScmItemEvents.MERGE_REQUEST, "merge_request");
    static final ToolWork ISSUES = work(ScmItemEvents.WORK_ITEM, "issue");

    private final WorkReads reads;
    private final GitLabWorkRowsRepository stored;
    private final GitLabWorkRows facts;

    /** The names of labels and milestones are asked, as each project has its own rows of them. */
    private static ToolWork work(ItemKind type, String table) {
        return new ToolWork(
                type,
                Set.of("project", "group"),
                Map.of(),
                Map.of("label", """
                EXISTS (SELECT 1 FROM gitlab.%1$s_label tag JOIN gitlab.label own ON own.id=tag.label_id
                  WHERE tag.%1$s_id=w.id AND own.name=ANY(CAST(:label AS text[])))
                """.formatted(table), "milestone", """
                EXISTS (SELECT 1 FROM gitlab.%s held JOIN gitlab.milestone own ON own.id=held.milestone_id
                  WHERE held.id=w.id AND NOT own.authored_text_erased
                    AND own.title=ANY(CAST(:milestone AS text[])))
                """.formatted(table)));
    }

    public CursorPageDTO<GitLabMergeRequestRowDTO> changes(
            long workspaceId, PersonAct act, Map<String, List<String>> parameters, ToolWork.Paging paging) {
        var page = reads.list(workspaceId, act, CHANGES, parameters, paging);
        var ids = ids(page);
        if (ids.isEmpty()) return new CursorPageDTO<>(List.of(), page.next());
        var found = stored.findListedChanges(workspaceId, ScmItemEvents.MERGE_REQUEST, ids).stream()
                .collect(Collectors.toMap(change -> Objects.requireNonNull(change.getId()), Function.identity()));
        var labels = facts.labels(ScmItemEvents.MERGE_REQUEST, ids);
        return new CursorPageDTO<>(
                page.rows().stream()
                        .map(row -> {
                            // It was removed since the list was read.
                            var change = found.get(row.sourceId());
                            if (change == null) return null;
                            var own = facts.listed(change);
                            return new GitLabMergeRequestRowDTO(
                                    row.work(),
                                    Long.toString(own.repositoryId()),
                                    change.getIid(),
                                    own.draft(),
                                    GitLabWorkLabelDTO.of(labels.getOrDefault(row.sourceId(), List.of())),
                                    own.milestone(),
                                    row.files() ? own.head() : null,
                                    row.files() ? own.base() : null,
                                    row.files() ? own.currentChecks() : null,
                                    own.mergeStatus(),
                                    change.getApproved());
                        })
                        .filter(Objects::nonNull)
                        .toList(),
                page.next());
    }

    public CursorPageDTO<GitLabIssueRowDTO> issues(
            long workspaceId, PersonAct act, Map<String, List<String>> parameters, ToolWork.Paging paging) {
        var page = reads.list(workspaceId, act, ISSUES, parameters, paging);
        var ids = ids(page);
        if (ids.isEmpty()) return new CursorPageDTO<>(List.of(), page.next());
        var found = stored.findListedIssues(workspaceId, ScmItemEvents.WORK_ITEM, ids).stream()
                .collect(Collectors.toMap(issue -> Objects.requireNonNull(issue.getId()), Function.identity()));
        var labels = facts.labels(ScmItemEvents.WORK_ITEM, ids);
        return new CursorPageDTO<>(
                page.rows().stream()
                        .map(row -> {
                            var issue = found.get(row.sourceId());
                            if (issue == null) return null;
                            var own = GitLabWorkRows.work(issue);
                            return new GitLabIssueRowDTO(
                                    row.work(),
                                    Long.toString(own.repositoryId()),
                                    issue.getIid(),
                                    GitLabWorkLabelDTO.of(labels.getOrDefault(row.sourceId(), List.of())),
                                    own.milestone());
                        })
                        .filter(Objects::nonNull)
                        .toList(),
                page.next());
    }

    public GitLabInsightsDTO insights(long workspaceId, PersonAct act, Map<String, List<String>> parameters) {
        var changes = reads.insights(workspaceId, act, CHANGES, "project", parameters);
        var issues = reads.insights(workspaceId, act, ISSUES, "project", parameters);
        var ids = new TreeSet<>(changes.places().keySet());
        ids.addAll(issues.places().keySet());
        return new GitLabInsightsDTO(
                changes.total(),
                issues.total(),
                changes.durations(),
                ids.stream()
                        .map(id -> new GitLabInsightsDTO.GitLabPlaceDTO(
                                id, changes.places().get(id), issues.places().get(id)))
                        .toList());
    }

    private static List<Long> ids(ToolWork.Page page) {
        return page.rows().stream().map(ToolWork.Row::sourceId).toList();
    }
}
