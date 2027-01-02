package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.AnswerPeople;
import de.tum.cit.aet.hephaestus.reviews.checks.BoardAudience;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Reads the answers about the work of one person, whatever the question, for a conversation with that person. */
@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
class OwnChecksRepository {
    private static final String MINE = CriterionAnswersRepository.OF_PERSON + """
        SELECT c.id,c.review_id,c.item_id,c.item_version,c.status,c.value,c.total,c.recorded_at,c.end_reason,
            coalesce(c.explanation,o.description) AS explanation,q.question,k.unit,o.label,o.interpretation,
            ARRAY(SELECT e.key FROM reviews.criterion_basis s
              JOIN public.learning_entry_version_view n ON n.id=s.learning_entry_version_id AND n.workspace_id=s.workspace_id
              JOIN public.learning_entry_view e ON e.id=n.learning_entry_id AND e.workspace_id=n.workspace_id
              WHERE s.criterion_version_id=q.id AND s.workspace_id=q.workspace_id ORDER BY s.ordinal) AS practices
        FROM mine JOIN reviews.review_check c ON c.id=mine.check_id AND c.workspace_id=:workspace
        JOIN public.review v ON v.id=c.review_id AND v.workspace_id=c.workspace_id AND v.origin<>'TRIAL'
          AND\s""" + BoardAudience.REVIEW_V + """

        JOIN reviews.criterion k ON k.id=c.criterion_id AND k.workspace_id=c.workspace_id
        JOIN reviews.criterion_version q ON q.id=c.criterion_version_id AND q.workspace_id=c.workspace_id
        LEFT JOIN reviews.answer_option o ON o.criterion_version_id=c.criterion_version_id AND o.key=c.option_key
          AND o.workspace_id=c.workspace_id
        WHERE NOT EXISTS (
        """
            + AnswerPeople.CHECK_LEAVES + ") AND ";

    private final JdbcClient jdbc;

    record Row(
            UUID check,
            UUID review,
            long item,
            String version,
            String status,
            @Nullable BigDecimal value,
            @Nullable BigDecimal total,
            Instant at,
            @Nullable String end,
            @Nullable String explanation,
            String question,
            @Nullable String unit,
            @Nullable String label,
            @Nullable String interpretation,
            List<String> practices) {}

    List<Row> newest(long workspace, long account, Instant since, int limit) {
        return jdbc.sql(MINE + """
                 c.status<>'NOT_APPLICABLE' AND (c.end_reason IS NULL OR c.end_reason NOT IN ('REPLACED','CORRECTED'))
                  AND c.recorded_at>=CAST(:since AS timestamptz)
                ORDER BY c.recorded_at DESC,c.id LIMIT :limit
                """)
                .param("workspace", workspace)
                .param("account", account)
                .param("since", Timestamp.from(since))
                .param("limit", limit)
                .query(OwnChecksRepository::row)
                .list();
    }

    /** One row or none. */
    List<Row> one(long workspace, long account, UUID check) {
        return jdbc.sql(MINE + " c.id=:check")
                .param("workspace", workspace)
                .param("account", account)
                .param("check", check)
                .query(OwnChecksRepository::row)
                .list();
    }

    private static Row row(ResultSet row, int index) throws SQLException {
        return new Row(
                row.getObject("id", UUID.class),
                row.getObject("review_id", UUID.class),
                row.getLong("item_id"),
                row.getString("item_version"),
                row.getString("status"),
                row.getBigDecimal("value"),
                row.getBigDecimal("total"),
                row.getTimestamp("recorded_at").toInstant(),
                row.getString("end_reason"),
                row.getString("explanation"),
                row.getString("question"),
                row.getString("unit"),
                row.getString("label"),
                row.getString("interpretation"),
                List.of((String[]) row.getArray("practices").getArray()));
    }

    /** Words of an item, as they are stored. Who may open the item through the connection may read them. */
    record Quoted(
            @Nullable Long item,
            @Nullable Long connection,
            @Nullable String partType,
            @Nullable String partKey,
            @Nullable Integer from,
            @Nullable Integer to,
            String words) {}

    /** The words that the answer and the Findings that explain it rest on. Each place stands once for a connection. */
    List<Quoted> quotes(long workspace, UUID check) {
        return jdbc.sql("""
                SELECT e.item_id,e.connection_id,e.part_type,e.part_key,e.start_line,e.end_line,e.quote
                FROM reviews.evidence e
                WHERE e.workspace_id=:workspace AND e.quote IS NOT NULL AND NOT e.is_requirement
                  AND (e.check_id=:check OR e.finding_version_id IN (SELECT l.finding_version_id
                    FROM reviews.check_finding l WHERE l.workspace_id=:workspace AND l.check_id=:check))
                GROUP BY e.item_id,e.connection_id,e.part_type,e.part_key,e.start_line,e.end_line,e.quote
                ORDER BY bool_or(e.check_id IS NOT NULL) DESC,min(e.ordinal),e.part_type,e.part_key,e.start_line
                """)
                .param("workspace", workspace)
                .param("check", check)
                .query((row, _) -> new Quoted(
                        row.getObject("item_id", Long.class),
                        row.getObject("connection_id", Long.class),
                        row.getString("part_type"),
                        row.getString("part_key"),
                        row.getObject("start_line", Integer.class),
                        row.getObject("end_line", Integer.class),
                        row.getString("quote")))
                .list();
    }
}
