package de.tum.cit.aet.hephaestus.reviews.checks;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toList;
import static java.util.stream.Collectors.toUnmodifiableMap;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.StaffFindings;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
class StaffFindingsRepository implements StaffFindings {
    private final JdbcClient jdbc;

    @Override
    public Map<UUID, Said> of(long workspaceId, Collection<UUID> versionIds) {
        if (versionIds.isEmpty()) return Map.of();
        var practices = practices(workspaceId, versionIds);
        var checks = checks(workspaceId, versionIds);
        return jdbc
                .sql("""
                SELECT v.id,v.finding_id,f.item_id,v.item_version,v.statement FROM reviews.finding_version v
                JOIN reviews.finding f ON f.id=v.finding_id AND f.workspace_id=v.workspace_id
                JOIN LATERAL (SELECT b.review_id FROM reviews.finding_version b
                  WHERE b.workspace_id=v.workspace_id AND b.finding_id=v.finding_id AND b.number<=v.number
                    AND b.review_id IS NOT NULL ORDER BY b.number DESC LIMIT 1) said ON true
                JOIN public.review r ON r.id=said.review_id AND r.workspace_id=v.workspace_id
                WHERE v.workspace_id=:workspace AND v.id IN (:versions) AND r.audience='OPERATIONAL' AND NOT EXISTS (
                """ + AnswerPeople.FINDING_LEAVES + ")")
                .param("workspace", workspaceId)
                .param("versions", versionIds)
                .query((row, _) -> {
                    var version = row.getObject("id", UUID.class);
                    return Map.entry(
                            version,
                            new Said(
                                    row.getObject("finding_id", UUID.class),
                                    row.getLong("item_id"),
                                    row.getString("item_version"),
                                    row.getString("statement"),
                                    practices.getOrDefault(version, List.of()),
                                    checks.getOrDefault(version, List.of())));
                })
                .list()
                .stream()
                .collect(toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /** With the name that the practice had when the Finding was said. */
    private Map<UUID, List<Practice>> practices(long workspace, Collection<UUID> versions) {
        return jdbc
                .sql("""
                SELECT b.finding_version_id,e.key,n.name FROM reviews.finding_basis b
                JOIN public.learning_entry_view e ON e.id=b.learning_entry_id AND e.workspace_id=b.workspace_id
                JOIN public.learning_entry_version_view n ON n.id=b.learning_entry_version_id
                  AND n.workspace_id=b.workspace_id
                WHERE b.workspace_id=:workspace AND b.finding_version_id IN (:versions)
                ORDER BY b.finding_version_id,b.ordinal
                """)
                .param("workspace", workspace)
                .param("versions", versions)
                .query((row, _) ->
                        Map.entry(row.getObject(1, UUID.class), new Practice(row.getString(2), row.getString(3))))
                .list()
                .stream()
                .collect(groupingBy(Map.Entry::getKey, mapping(Map.Entry::getValue, toList())));
    }

    /** A later review can give a Finding an answer that only a person may read, so each answer has its own test. */
    private Map<UUID, List<Check>> checks(long workspace, Collection<UUID> versions) {
        return jdbc
                .sql("""
                SELECT l.finding_version_id,c.id,q.question,o.label FROM reviews.check_finding l
                JOIN reviews.review_check c ON c.id=l.check_id AND c.workspace_id=l.workspace_id
                JOIN public.review r ON r.id=c.review_id AND r.workspace_id=c.workspace_id
                JOIN reviews.criterion_version q ON q.id=c.criterion_version_id AND q.workspace_id=c.workspace_id
                LEFT JOIN reviews.answer_option o ON o.criterion_version_id=c.criterion_version_id
                  AND o.key=c.option_key AND o.workspace_id=c.workspace_id
                WHERE l.workspace_id=:workspace AND l.finding_version_id IN (:versions) AND r.audience='OPERATIONAL'
                ORDER BY l.finding_version_id,c.occurred_at,c.id
                """)
                .param("workspace", workspace)
                .param("versions", versions)
                .query((row, _) -> Map.entry(
                        row.getObject(1, UUID.class),
                        new Check(row.getObject(2, UUID.class), row.getString(3), row.getString(4))))
                .list()
                .stream()
                .collect(groupingBy(Map.Entry::getKey, mapping(Map.Entry::getValue, toList())));
    }
}
