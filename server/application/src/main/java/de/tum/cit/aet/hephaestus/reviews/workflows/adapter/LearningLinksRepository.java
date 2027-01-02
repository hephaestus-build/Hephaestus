package de.tum.cit.aet.hephaestus.reviews.workflows.adapter;

import de.tum.cit.aet.hephaestus.learning.LearningEntryLinks;
import de.tum.cit.aet.hephaestus.learning.LearningLink;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class LearningLinksRepository implements LearningEntryLinks {
    private final JdbcClient jdbc;

    @Override
    public Map<Long, List<LearningLink>> of(long workspaceId) {
        record Row(long entry, LearningLink link) {}
        return jdbc
                .sql("""
                SELECT e.id,named.link FROM public.learning_entry_view e CROSS JOIN LATERAL (
                  SELECT 'CRITERION' AS link WHERE
                    EXISTS (SELECT FROM reviews.criterion_learning l
                      WHERE l.learning_entry_id=e.id AND l.workspace_id=e.workspace_id)
                    OR EXISTS (SELECT FROM public.learning_entry_version_view v
                      JOIN reviews.criterion_basis b ON b.learning_entry_version_id=v.id AND b.workspace_id=v.workspace_id
                      WHERE v.learning_entry_id=e.id AND v.workspace_id=e.workspace_id)
                  UNION ALL SELECT 'FINDING' WHERE
                    EXISTS (SELECT FROM reviews.finding_learning l
                      WHERE l.learning_entry_id=e.id AND l.workspace_id=e.workspace_id)
                    OR EXISTS (SELECT FROM public.learning_entry_version_view v
                      JOIN reviews.finding_basis b ON b.learning_entry_version_id=v.id AND b.workspace_id=v.workspace_id
                      WHERE v.learning_entry_id=e.id AND v.workspace_id=e.workspace_id)) named
                WHERE e.workspace_id=:workspace ORDER BY e.id,named.link
                """)
                .param("workspace", workspaceId)
                .query((row, _) -> new Row(row.getLong("id"), LearningLink.valueOf(row.getString("link"))))
                .list()
                .stream()
                .collect(Collectors.groupingBy(Row::entry, Collectors.mapping(Row::link, Collectors.toList())));
    }
}
