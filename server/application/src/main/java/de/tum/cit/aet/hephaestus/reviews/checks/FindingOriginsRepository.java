package de.tum.cit.aet.hephaestus.reviews.checks;

import static java.util.stream.Collectors.toUnmodifiableMap;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingOrigins;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
class FindingOriginsRepository implements FindingOrigins {
    private final JdbcClient jdbc;

    @Override
    public Map<UUID, Origin> of(long workspaceId, long accountId, Collection<UUID> versionIds) {
        if (versionIds.isEmpty()) return Map.of();
        return jdbc
                .sql("""
                SELECT v.id,v.item_version,
                  coalesce(v.review_id,(SELECT b.review_id FROM reviews.finding_version b
                    WHERE b.finding_id=v.finding_id AND b.workspace_id=v.workspace_id AND b.number<v.number
                      AND b.review_id IS NOT NULL ORDER BY b.number DESC LIMIT 1)) AS review_id,
                  ARRAY(SELECT DISTINCT l.check_id FROM reviews.check_finding l
                    JOIN reviews.check_person p ON p.check_id=l.check_id AND p.workspace_id=l.workspace_id
                """ + AnswerPeople.ACCOUNT + """
                    WHERE l.finding_version_id=v.id AND l.workspace_id=v.workspace_id AND who.account_id=:account) AS checks,
                  ARRAY(SELECT DISTINCT b.learning_entry_id FROM reviews.finding_basis b
                    WHERE b.finding_version_id=v.id AND b.workspace_id=v.workspace_id
                      AND b.learning_entry_id IS NOT NULL) AS practices
                FROM reviews.finding_version v WHERE v.workspace_id=:workspace AND v.id IN (:versions)
                """)
                .param("workspace", workspaceId)
                .param("account", accountId)
                .param("versions", versionIds)
                .query((row, _) -> Map.entry(
                        row.getObject("id", UUID.class),
                        new Origin(
                                row.getObject("review_id", UUID.class),
                                row.getString("item_version"),
                                Set.of((UUID[]) row.getArray("checks").getArray()),
                                Set.of((Long[]) row.getArray("practices").getArray()))))
                .list()
                .stream()
                .collect(toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
    }
}
