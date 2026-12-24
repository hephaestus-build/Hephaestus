package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountPrivateReviewExport;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.PrivateReviews;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** The results of an ended version are deleted, so the export never holds an observation of work that is gone. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PrivateReviewExportAdapter implements AccountPrivateReviewExport {
    private static final String OBSERVATIONS =
            "SELECT s.slug, r.review_id, r.item_version, COALESCE(p.name, 'Practice') AS practice, r.outcome,"
                    + " r.summary, r.explanation, r.recorded_at,"
                    + " ARRAY(SELECT x.summary FROM problem x WHERE x.result_id = r.id"
                    + " AND x.workspace_id = r.workspace_id AND x.summary IS NOT NULL ORDER BY x.id) AS problems"
                    + " FROM result r"
                    + " JOIN review v ON v.id = r.review_id AND v.workspace_id = r.workspace_id"
                    + " JOIN workspace s ON s.id = r.workspace_id"
                    + " LEFT JOIN practice_version p ON p.id = r.practice_version_id AND p.workspace_id = r.workspace_id"
                    + " WHERE v.requested_by_id = ? AND " + PrivateReviews.REVIEW_V
                    + " ORDER BY r.recorded_at, r.id";

    private final JdbcTemplate jdbc;

    @Override
    public List<Observation> observations(long accountId) {
        return jdbc.query(
                OBSERVATIONS,
                (row, number) -> new Observation(
                        row.getString("slug"),
                        row.getObject("review_id", UUID.class),
                        row.getString("item_version"),
                        row.getString("practice"),
                        row.getString("outcome"),
                        row.getString("summary"),
                        row.getString("explanation"),
                        List.of((String[]) row.getArray("problems").getArray()),
                        row.getTimestamp("recorded_at").toInstant()),
                accountId);
    }
}
