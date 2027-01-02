package de.tum.cit.aet.hephaestus.reviews.checks;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toList;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.BoardFindings;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
public class BoardFindingsRepository implements BoardFindings {
    /** A later version {@code n} of the Finding of {@code v} by which a person took its words back. */
    private static final String TAKEN_BACK = """
        EXISTS (SELECT FROM reviews.finding_version n WHERE n.finding_id=v.finding_id AND n.workspace_id=v.workspace_id
          AND n.number>v.number AND (n.state='WITHDRAWN' OR num_nonnulls(n.review_id,n.run_id)=0))
        """;
    /** The last version {@code v} of each Finding {@code f} that this Review said, or that a person made of it. */
    private static final String SAID = """
        SELECT v.id,v.item_version,v.kind,v.severity,v.statement,v.explanation FROM reviews.finding f
        JOIN LATERAL (SELECT max(a.number) AS number FROM reviews.finding_version a WHERE a.finding_id=f.id
          AND a.workspace_id=f.workspace_id AND a.review_id=:review) said ON said.number IS NOT NULL
        JOIN LATERAL (SELECT * FROM reviews.finding_version a WHERE a.finding_id=f.id AND a.workspace_id=f.workspace_id
          AND a.number>=said.number AND NOT EXISTS (SELECT FROM reviews.finding_version b WHERE b.finding_id=f.id
            AND b.workspace_id=f.workspace_id AND b.number>said.number AND b.number<=a.number AND b.review_id<>:review)
          ORDER BY a.number DESC LIMIT 1) v ON v.state='ACTIVE'
        WHERE f.workspace_id=:workspace AND f.item_id=:item AND NOT
        """ + TAKEN_BACK + " AND NOT EXISTS (" + AnswerPeople.FINDING_LEAVES + """
        ) ORDER BY v.kind,array_position(ARRAY['CRITICAL','MAJOR','MINOR']::text[],v.severity::text),f.id
        """;
    /** Those of these versions {@code v} that nobody took back. */
    private static final String STANDING =
            "SELECT v.id,v.item_version FROM reviews.finding_version v JOIN reviews.finding f"
                    + " ON f.id=v.finding_id AND f.workspace_id=v.workspace_id WHERE v.workspace_id=:workspace"
                    + " AND v.id IN (:versions) AND v.state='ACTIVE' AND NOT " + TAKEN_BACK + " AND NOT EXISTS ("
                    + AnswerPeople.FINDING_LEAVES + ")";

    private final JdbcClient jdbc;
    private final ItemIndexService items;
    private final SubmittedVersions versions;
    private final SourceSuppressions suppressions;

    private record Row(
            UUID id,
            String boardVersion,
            boolean positive,
            @Nullable String severity,
            String statement,
            @Nullable String explanation) {}

    @Override
    public List<Found> ofReview(long workspaceId, long itemId, UUID reviewId) {
        var rows = jdbc.sql(SAID)
                .param("workspace", workspaceId)
                .param("item", itemId)
                .param("review", reviewId)
                .query((row, _) -> new Row(
                        row.getObject(1, UUID.class),
                        row.getString(2),
                        "POSITIVE".equals(row.getString(3)),
                        row.getString(4),
                        row.getString(5),
                        row.getString(6)))
                .list();
        var boardVersions = rows.stream().map(Row::boardVersion).collect(Collectors.toSet());
        if (rows.isEmpty() || !available(workspaceId, itemId, boardVersions).containsAll(boardVersions))
            return List.of();
        var quotes = quotes(workspaceId, rows.stream().map(Row::id).toList());
        return rows.stream()
                .map(row -> new Found(
                        row.id(),
                        UUID.fromString(row.boardVersion()),
                        row.positive(),
                        row.severity(),
                        row.statement(),
                        row.explanation(),
                        quotes.getOrDefault(row.id(), List.of())))
                .toList();
    }

    /** Those of these versions of the board whose content a reader may see. */
    private Set<String> available(long workspaceId, long itemId, Set<String> boardVersions) {
        var board = items.submissionIds(workspaceId, List.of(itemId)).get(itemId);
        if (board == null
                || !suppressions
                        .suppressed(workspaceId, ItemKind.CAPTURED_BOARD, Set.of(board))
                        .isEmpty()) return Set.of();
        var refs = boardVersions.stream()
                .map(version -> SubmittedVersions.Ref.of(board, version))
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        var states = versions.states(workspaceId, refs);
        return refs.stream()
                .filter(ref -> states.get(ref) == SubmittedVersions.State.AVAILABLE)
                .map(ref -> ref.versionId().toString())
                .collect(Collectors.toSet());
    }

    /** Those of these versions of Findings about the board that a reader of it may see and that nobody took back. */
    public Set<UUID> standing(long workspaceId, long itemId, Collection<UUID> versionIds) {
        if (versionIds.isEmpty()) return Set.of();
        record Said(UUID id, String boardVersion) {}
        var said = jdbc.sql(STANDING + " AND f.item_id=:item")
                .param("workspace", workspaceId)
                .param("item", itemId)
                .param("versions", versionIds)
                .query((row, _) -> new Said(row.getObject(1, UUID.class), row.getString(2)))
                .list();
        if (said.isEmpty()) return Set.of();
        var available = available(
                workspaceId, itemId, said.stream().map(Said::boardVersion).collect(Collectors.toSet()));
        return said.stream()
                .filter(one -> available.contains(one.boardVersion()))
                .map(Said::id)
                .collect(Collectors.toSet());
    }

    /**
     * An answer of a Review of a board.
     *
     * @param standing how the answer compares with the expectation, or null when the question has none
     * @param label the answer in words, or null for a number and for a question without an answer
     */
    public record Answered(
            UUID checkId,
            String question,
            String status,
            @Nullable String standing,
            @Nullable String label,
            @Nullable BigDecimal value,
            @Nullable BigDecimal total,
            @Nullable String unit,
            @Nullable String explanation,
            Instant recordedAt) {}

    /** What the Review answered last to each question, in the order of its Workflows. */
    public List<Answered> answers(long workspaceId, UUID reviewId) {
        return jdbc.sql("""
                SELECT c.id,q.question,c.status,o.interpretation,o.label,c.value,c.total,k.unit,
                    coalesce(c.explanation,o.description) AS explanation,c.recorded_at
                FROM reviews.review_check c
                JOIN reviews.criterion k ON k.id=c.criterion_id AND k.workspace_id=c.workspace_id
                JOIN reviews.criterion_version q ON q.id=c.criterion_version_id AND q.workspace_id=c.workspace_id
                JOIN reviews.review_coverage s ON s.review_id=c.review_id AND s.criterion_id=c.criterion_id
                  AND s.item_id=c.item_id AND s.workspace_id=c.workspace_id
                JOIN reviews.workflow_version_criterion w ON w.workflow_version_id=s.workflow_version_id
                  AND w.criterion_id=s.criterion_id AND w.workspace_id=s.workspace_id
                LEFT JOIN reviews.answer_option o ON o.criterion_version_id=c.criterion_version_id AND o.key=c.option_key
                  AND o.workspace_id=c.workspace_id
                WHERE c.workspace_id=:workspace AND c.review_id=:review AND NOT EXISTS (
                  SELECT FROM reviews.review_check n WHERE n.replaces_id=c.id AND n.workspace_id=c.workspace_id
                    AND n.review_id=c.review_id) AND NOT EXISTS (
                """ + AnswerPeople.CHECK_LEAVES + ") ORDER BY w.workflow_key,w.position,c.occurred_at,c.id")
                .param("workspace", workspaceId)
                .param("review", reviewId)
                .query((row, _) -> new Answered(
                        row.getObject("id", UUID.class),
                        row.getString("question"),
                        row.getString("status"),
                        row.getString("interpretation"),
                        row.getString("label"),
                        row.getBigDecimal("value"),
                        row.getBigDecimal("total"),
                        row.getString("unit"),
                        row.getString("explanation"),
                        row.getTimestamp("recorded_at").toInstant()))
                .list();
    }

    /** The answers that each of these versions of Findings explains. */
    public Map<UUID, List<UUID>> explained(long workspaceId, Collection<UUID> versionIds) {
        if (versionIds.isEmpty()) return Map.of();
        return jdbc
                .sql("SELECT finding_version_id,check_id FROM reviews.check_finding WHERE workspace_id=:workspace"
                        + " AND finding_version_id IN (:versions) ORDER BY finding_version_id,check_id")
                .param("workspace", workspaceId)
                .param("versions", versionIds)
                .query((row, _) -> Map.entry(row.getObject(1, UUID.class), row.getObject(2, UUID.class)))
                .list()
                .stream()
                .collect(groupingBy(Map.Entry::getKey, mapping(Map.Entry::getValue, toList())));
    }

    /** The elements of the board that each of these answers and versions of Findings cites, the subject first. */
    public Map<UUID, List<String>> elements(long workspaceId, long itemId, Collection<UUID> owners) {
        if (owners.isEmpty()) return Map.of();
        return jdbc
                .sql("""
                SELECT coalesce(check_id,finding_version_id) AS owner,part_key FROM reviews.evidence
                WHERE workspace_id=:workspace AND item_id=:item AND part_type='node' AND part_key IS NOT NULL
                  AND (check_id IN (:owners) OR finding_version_id IN (:owners))
                GROUP BY owner,part_key ORDER BY owner,bool_or(is_subject) DESC,min(ordinal)
                """)
                .param("workspace", workspaceId)
                .param("item", itemId)
                .param("owners", owners)
                .query((row, _) -> Map.entry(row.getObject(1, UUID.class), row.getString(2)))
                .list()
                .stream()
                .collect(groupingBy(Map.Entry::getKey, mapping(Map.Entry::getValue, toList())));
    }

    private Map<UUID, List<String>> quotes(long workspaceId, List<UUID> versionIds) {
        return jdbc
                .sql("""
                SELECT finding_version_id,quote FROM reviews.evidence WHERE workspace_id=:workspace
                  AND finding_version_id IN (:versions) AND quote IS NOT NULL
                ORDER BY finding_version_id,is_subject DESC,ordinal
                """)
                .param("workspace", workspaceId)
                .param("versions", versionIds)
                .query((row, _) -> Map.entry(row.getObject(1, UUID.class), row.getString(2)))
                .list()
                .stream()
                .collect(groupingBy(Map.Entry::getKey, mapping(Map.Entry::getValue, toList())));
    }

    @Override
    public Optional<UUID> previous(long workspaceId, long itemId, UUID reviewId) {
        return jdbc.sql("""
                SELECT p.id FROM public.review p JOIN public.review r ON r.workspace_id=p.workspace_id
                  AND r.item_id=p.item_id AND r.id=:review
                WHERE p.workspace_id=:workspace AND p.item_id=:item AND p.id<>r.id AND p.kind='ITEM'
                  AND p.audience='BOARD' AND p.admitted_at<coalesce(r.admitted_at,'infinity')
                  AND EXISTS (SELECT FROM reviews.review_check c WHERE c.review_id=p.id AND c.workspace_id=p.workspace_id)
                ORDER BY p.admitted_at DESC,p.id LIMIT 1
                """)
                .param("workspace", workspaceId)
                .param("item", itemId)
                .param("review", reviewId)
                .query(UUID.class)
                .optional();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hold(long workspaceId, Collection<UUID> versionIds) {
        if (versionIds.isEmpty()) return true;
        var wanted = Set.copyOf(versionIds);
        var boards = jdbc.sql("SELECT DISTINCT item_version FROM reviews.finding_version WHERE workspace_id=:workspace"
                        + " AND id IN (:versions)")
                .param("workspace", workspaceId)
                .param("versions", wanted)
                .query((row, _) -> UUID.fromString(row.getString(1)))
                .list();
        versions.holdAll(workspaceId, boards);
        jdbc.sql("""
                SELECT f.id FROM reviews.finding f WHERE f.workspace_id=:workspace AND f.id IN (
                  SELECT v.finding_id FROM reviews.finding_version v WHERE v.workspace_id=:workspace AND v.id IN (:versions))
                ORDER BY f.id FOR UPDATE
                """)
                .param("workspace", workspaceId)
                .param("versions", wanted)
                .query(UUID.class)
                .list();
        // A lock that waited does not show what the other transaction wrote. So this is a second statement.
        return jdbc.sql(STANDING)
                        .param("workspace", workspaceId)
                        .param("versions", wanted)
                        .query((row, _) -> row.getObject(1, UUID.class))
                        .list()
                        .size()
                == wanted.size();
    }
}
