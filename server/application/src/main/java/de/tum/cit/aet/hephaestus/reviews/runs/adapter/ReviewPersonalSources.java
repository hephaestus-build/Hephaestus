package de.tum.cit.aet.hephaestus.reviews.runs.adapter;

import de.tum.cit.aet.hephaestus.ai.usage.contract.PersonalReviews;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SourceItems;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewPersonalSources implements PersonalReviews {
    private final NamedParameterJdbcTemplate jdbc;
    private final SourceItems sources;

    @Override
    public Set<UUID> reviewIds(
            @Nullable Long accountId,
            List<Long> scmArtifactIds,
            List<Long> conversationIds,
            List<Long> outlineDocumentIds) {
        var items = sources.find(scmArtifactIds, conversationIds, outlineDocumentIds);
        var reviews = jdbc.query(
                """
            WITH matches AS (
                SELECT * FROM unnest(:workspaces, :itemIds, :direct) AS m(workspace_id, item_id, direct)
            )
            SELECT id FROM review WHERE requested_by_id=:account
            UNION SELECT r.id FROM review r JOIN review_person p
                ON (p.review_id,p.workspace_id)=(r.id,r.workspace_id) WHERE p.account_id=:account
            UNION SELECT r.id FROM review r JOIN review_check x
                ON (x.review_id,x.workspace_id)=(r.id,r.workspace_id) WHERE x.about_account_id=:account
            UNION SELECT r.id FROM review r JOIN matches m
                ON (m.workspace_id,m.item_id)=(r.workspace_id,r.item_id)
            UNION SELECT r.id FROM review r JOIN review_item a
                ON (a.review_id,a.workspace_id)=(r.id,r.workspace_id) JOIN matches m
                ON (m.workspace_id,m.item_id)=(a.workspace_id,a.item_id) WHERE m.direct
            """,
                Map.of(
                        "account", Objects.requireNonNullElse(accountId, -1L),
                        "workspaces",
                                new SqlArrayValue(
                                        "bigint",
                                        items.stream()
                                                .map(SourceItems.Match::workspaceId)
                                                .toArray()),
                        "itemIds",
                                new SqlArrayValue(
                                        "bigint",
                                        items.stream()
                                                .map(SourceItems.Match::itemId)
                                                .toArray()),
                        "direct",
                                new SqlArrayValue(
                                        "boolean",
                                        items.stream()
                                                .map(SourceItems.Match::direct)
                                                .toArray())),
                (row, n) -> Objects.requireNonNull(row.getObject(1, UUID.class)));
        return Set.copyOf(reviews);
    }
}
