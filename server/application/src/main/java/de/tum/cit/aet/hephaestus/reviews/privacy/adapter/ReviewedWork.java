package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.evidence.ShownWork;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** A copy can name its review without a direct reference to the item that showed the work. */
@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewedWork implements ShownWork.Source {
    private final JdbcClient jdbc;

    @Override
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public Map<Long, Instant> of(long workspaceId, PersonScope person) {
        var items = new HashMap<Long, Instant>();
        jdbc.sql("""
                SELECT r.item_id, min(a.created_at)
                FROM review r JOIN public.artifact_contribution a ON a.workspace_id=r.workspace_id AND a.review_id=r.id
                WHERE r.workspace_id=:workspaceId AND r.item_id IS NOT NULL
                  AND (a.account_id=:account OR a.source_key=ANY(CAST(:writers AS text[])))
                GROUP BY r.item_id
                """)
                .param("workspaceId", workspaceId)
                .param("account", person.accountId())
                .param(
                        "writers",
                        person.identities().stream()
                                .map(SourceDependencies::writer)
                                .toArray(String[]::new))
                .query(row -> {
                    items.put(
                            row.getLong(1),
                            Objects.requireNonNull(row.getTimestamp(2)).toInstant());
                });
        return items;
    }
}
