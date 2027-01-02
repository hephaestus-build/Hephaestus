package de.tum.cit.aet.hephaestus.reviews.checks;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toList;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingNews;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingNews.About;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingNews.News;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingWords;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.StoppedFindings;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
public class FindingNewsRepository implements FindingWords, StoppedFindings {
    /** What these versions {@code v} say, compared with the version before. */
    private static final String SAID = """
        SELECT v.finding_id,v.id,v.kind='POSITIVE' AS positive,v.severity,CASE
            WHEN v.state='RESOLVED' THEN CASE v.kind WHEN 'POSITIVE' THEN 'LAPSED' ELSE 'REPAIRED' END
            WHEN v.state='WITHDRAWN' THEN 'WITHDRAWN'
            WHEN p.id IS NULL THEN 'FIRST'
            WHEN p.state='WITHDRAWN' THEN 'RETURNED'
            WHEN p.statement=v.statement THEN 'AGAIN'
            ELSE 'CHANGED' END AS news
        FROM reviews.finding_version v
        LEFT JOIN reviews.finding_version p ON p.finding_id=v.finding_id AND p.workspace_id=v.workspace_id
          AND p.number=v.number-1
        WHERE v.workspace_id=:workspace AND
        """;
    /**
     * The active Findings of the item that lost their last answer in this review, and that nobody said again. The answer
     * that took its place tells why.
     */
    private static final String LEFT = """
        SELECT v.finding_id,v.id,f.kind='POSITIVE' AS positive,NULL AS severity,CASE
            WHEN bool_or(n.status IN ('ANSWERED','NOT_APPLICABLE')) IS NOT TRUE THEN 'LAPSED'
            WHEN v.item_version=:itemVersion THEN 'WITHDRAWN'
            WHEN f.kind='POSITIVE' THEN 'LAPSED'
            ELSE 'REPAIRED' END AS news
        FROM reviews.finding f
        JOIN LATERAL (SELECT * FROM reviews.finding_version a WHERE a.finding_id=f.id AND a.workspace_id=f.workspace_id
          ORDER BY a.number DESC LIMIT 1) v ON v.state='ACTIVE'
        JOIN reviews.check_finding l ON l.finding_version_id=v.id AND l.workspace_id=v.workspace_id
        JOIN reviews.review_check c ON c.id=l.check_id AND c.workspace_id=l.workspace_id
        LEFT JOIN reviews.review_check n ON n.replaces_id=c.id AND n.workspace_id=c.workspace_id AND n.review_id=:review
        WHERE f.workspace_id=:workspace AND f.item_id=:item AND v.run_id IS DISTINCT FROM :run
        GROUP BY v.finding_id,v.id,v.item_version,f.kind
        HAVING bool_and(c.ended_at IS NOT NULL) AND bool_or(c.ended_at=cast(:at AS timestamptz))
        """;

    private static final String ABOUT = """
        SELECT DISTINCT l.finding_version_id,who.account_id,
            coalesce(k.responsible_scope='ITEM' AND k.responsible_role='author',false) AS author
        FROM reviews.check_finding l
        JOIN reviews.review_check c ON c.id=l.check_id AND c.workspace_id=l.workspace_id
        JOIN reviews.criterion k ON k.id=c.criterion_id AND k.workspace_id=c.workspace_id
        JOIN reviews.check_person p ON p.check_id=c.id AND p.workspace_id=c.workspace_id
        """ + AnswerPeople.ACCOUNT + """
        WHERE l.workspace_id=:workspace AND l.finding_version_id IN (:versions)
        ORDER BY l.finding_version_id,who.account_id
        """;

    /** The versions that explain an answer to a question without a responsible role, and no answer to another one. */
    private static final String UNNAMED = """
        SELECT l.finding_version_id FROM reviews.check_finding l
        JOIN reviews.review_check c ON c.id=l.check_id AND c.workspace_id=l.workspace_id
        JOIN reviews.criterion k ON k.id=c.criterion_id AND k.workspace_id=c.workspace_id
        WHERE l.workspace_id=:workspace AND l.finding_version_id IN (:versions)
        GROUP BY l.finding_version_id HAVING bool_and(k.responsible_role IS NULL)
        """;

    private final JdbcClient jdbc;

    /**
     * In the transaction that stored what this run found at {@code at}.
     *
     * @param unnamed whom a Finding is told to when its question holds nobody responsible
     */
    public List<FindingNews> of(CriterionChecks.By by, List<About> unnamed, Instant at) {
        return news(
                by.workspace(),
                unnamed,
                jdbc.sql(SAID + " v.run_id=:run UNION ALL " + LEFT + " ORDER BY 1")
                        .param("workspace", by.workspace())
                        .param("item", by.item())
                        .param("review", by.review())
                        .param("run", by.run())
                        .param("itemVersion", by.version())
                        .param("at", Timestamp.from(at)));
    }

    /** In the transaction that stored what an admin decided at {@code at} about Findings of the item. */
    public List<FindingNews> decided(long workspace, long item, Instant at) {
        return news(
                workspace,
                // Whoever was told before hears of the decision through the plan, which asks for nobody new.
                List.of(),
                jdbc.sql(SAID + """
                 v.run_id IS NULL AND v.recorded_at=cast(:at AS timestamptz) AND EXISTS (SELECT FROM reviews.finding f
                    WHERE f.id=v.finding_id AND f.workspace_id=v.workspace_id AND f.item_id=:item)
                ORDER BY 1
                """)
                        .param("workspace", workspace)
                        .param("item", item)
                        .param("at", Timestamp.from(at)));
    }

    private List<FindingNews> news(long workspace, List<About> unnamed, JdbcClient.StatementSpec query) {
        record Row(
                UUID finding,
                UUID version,
                News news,
                boolean positive,
                @Nullable String severity) {}
        var rows = query.query((row, _) -> new Row(
                        row.getObject(1, UUID.class),
                        row.getObject(2, UUID.class),
                        News.valueOf(row.getString("news")),
                        row.getBoolean("positive"),
                        row.getString("severity")))
                .list();
        if (rows.isEmpty()) return List.of();
        var about = about(workspace, unnamed, rows.stream().map(Row::version).toList());
        return rows.stream()
                .map(row -> switch (row.news()) {
                    case FIRST, AGAIN, CHANGED, RETURNED ->
                        new FindingNews(
                                row.finding(),
                                row.version(),
                                row.news(),
                                row.positive(),
                                row.severity(),
                                about.getOrDefault(row.version(), List.of()));
                    case REPAIRED, WITHDRAWN, LAPSED ->
                        new FindingNews(row.finding(), row.version(), row.news(), row.positive(), null, List.of());
                })
                .toList();
    }

    private Map<UUID, List<About>> about(long workspace, List<About> unnamed, List<UUID> versions) {
        record Row(UUID version, About about) {}
        var about = new HashMap<>(jdbc
                .sql(ABOUT)
                .param("workspace", workspace)
                .param("versions", versions)
                .query((row, _) -> new Row(row.getObject(1, UUID.class), new About(row.getLong(2), row.getBoolean(3))))
                .list()
                .stream()
                .collect(groupingBy(Row::version, mapping(Row::about, toList()))));
        if (unnamed.isEmpty()) return about;
        jdbc.sql(UNNAMED)
                .param("workspace", workspace)
                .param("versions", versions)
                .query(UUID.class)
                .list()
                .forEach(version -> about.put(version, unnamed));
        return about;
    }

    @Override
    public Map<UUID, Words> of(long workspaceId, Collection<UUID> versionIds) {
        if (versionIds.isEmpty()) return Map.of();
        record Row(UUID version, Place place) {}
        var places = jdbc
                .sql("""
                SELECT e.finding_version_id,e.part_type,e.part_key,e.start_line,e.end_line,e.side
                FROM reviews.evidence e JOIN reviews.finding_version v ON v.id=e.finding_version_id
                  AND v.workspace_id=e.workspace_id
                JOIN reviews.finding f ON f.id=v.finding_id AND f.workspace_id=v.workspace_id AND f.item_id=e.item_id
                WHERE e.workspace_id=:workspace AND e.finding_version_id IN (:versions) AND e.kind='LOCATION'
                ORDER BY e.finding_version_id,e.is_subject DESC,e.ordinal
                """)
                .param("workspace", workspaceId)
                .param("versions", versionIds)
                .query((row, _) -> new Row(
                        row.getObject(1, UUID.class),
                        new Place(
                                row.getString(2),
                                row.getString(3),
                                row.getObject(4, Integer.class),
                                row.getObject(5, Integer.class),
                                "OLD".equals(row.getString(6)))))
                .list()
                .stream()
                .collect(groupingBy(Row::version, mapping(Row::place, toList())));
        return jdbc
                .sql("""
                SELECT v.id,v.finding_id,v.statement,v.explanation FROM reviews.finding_version v
                JOIN reviews.finding f ON f.id=v.finding_id AND f.workspace_id=v.workspace_id
                WHERE v.workspace_id=:workspace AND v.id IN (:versions) AND NOT EXISTS (
                """ + AnswerPeople.FINDING_LEAVES + ")")
                .param("workspace", workspaceId)
                .param("versions", versionIds)
                .query((row, _) -> Map.entry(
                        row.getObject(1, UUID.class),
                        new Words(
                                row.getObject(2, UUID.class),
                                row.getString(3),
                                row.getString(4),
                                places.getOrDefault(row.getObject(1, UUID.class), List.of()))))
                .list()
                .stream()
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /** The run that said the words names the Workflow, because a Finding need not explain an answer. */
    @Override
    public Set<UUID> among(long workspaceId, Collection<UUID> versionIds) {
        if (versionIds.isEmpty()) return Set.of();
        return Set.copyOf(jdbc.sql("""
                SELECT v.id FROM reviews.finding_version v
                JOIN LATERAL (SELECT a.review_id,a.run_id FROM reviews.finding_version a
                    WHERE a.workspace_id=v.workspace_id AND a.finding_id=v.finding_id AND a.number<=v.number
                      AND a.run_id IS NOT NULL ORDER BY a.number DESC LIMIT 1) said ON true
                JOIN public.review r ON r.id=said.review_id AND r.workspace_id=v.workspace_id
                JOIN public.review_assignment n ON n.run_id=said.run_id AND n.workspace_id=v.workspace_id
                JOIN public.workflow_head h ON h.workspace_id=v.workspace_id
                  AND h.workflow_key=n.workflow_version->>'workflow'
                WHERE v.workspace_id=:workspace AND v.id IN (:versions)
                  AND (h.off_version_id IS NOT NULL OR h.turned_off_at>=r.created_at)
                """)
                .param("workspace", workspaceId)
                .param("versions", versionIds)
                .query((row, _) -> row.getObject(1, UUID.class))
                .list());
    }
}
