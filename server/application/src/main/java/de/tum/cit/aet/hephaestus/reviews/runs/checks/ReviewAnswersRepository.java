package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.AnswerEnd;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.AnswerForm;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.AnswerOptionDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.AnswerStatus;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.AskedCriterionDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.ConcernedPersonDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.DisputeAbout;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.DisputeDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.DisputeDecision;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.EarlierAnswerDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.EvidenceForm;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.FindingKind;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.FindingSeverity;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.FindingState;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.InconclusiveReason;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.Interpretation;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.NamedPracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.NotCheckedDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.NotCheckedReason;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.RecordedCheckDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.WorkEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.WorkFindingDTO;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Reads what one review answered and concluded. Its caller decides who may read the work that the review is about. */
@Repository
@RequiredArgsConstructor
@Transactional(readOnly = true)
class ReviewAnswersRepository {
    /** The rows of {@code people}, each a provider user and an account, whose erasure runs or is done. */
    private static String leaving(String people) {
        return """
            SELECT FROM (%s) person LEFT JOIN public.provider_user u ON u.id=person.provider_user_id
            LEFT JOIN public.account a ON a.id=person.account_id
            WHERE a.status IN ('DELETING','DELETED')
              OR public.person_identity_erased(u.server_id,u.provider_user_key,u.provider_team_id)
            """.formatted(people);
    }

    /**
     * Whether an erasure that still runs reaches the answer {@code c}: it is about the person, or a quote of it has their
     * words. The erasure removes both in several steps, so until it ends the answer stays away as a whole.
     */
    static final String CHECK_LEAVES = leaving("""
        SELECT p.provider_user_id,p.account_id FROM reviews.check_person p
          WHERE p.check_id=c.id AND p.workspace_id=c.workspace_id
        UNION ALL
        SELECT p.provider_user_id,p.account_id FROM reviews.evidence e JOIN reviews.evidence_person p
          ON p.evidence_id=e.id AND p.workspace_id=e.workspace_id
          WHERE e.check_id=c.id AND e.workspace_id=c.workspace_id
        """);
    /** The same for the Finding {@code f}, also when it explains an answer that stays away. */
    static final String FINDING_LEAVES = """
        SELECT FROM reviews.finding_version a WHERE a.workspace_id=f.workspace_id AND a.finding_id=f.id AND (
          EXISTS (
        """ + leaving("""
        SELECT p.provider_user_id,p.account_id FROM reviews.evidence e JOIN reviews.evidence_person p
          ON p.evidence_id=e.id AND p.workspace_id=e.workspace_id
          WHERE e.finding_version_id=a.id AND e.workspace_id=a.workspace_id
        """) + """
          ) OR EXISTS (SELECT FROM reviews.check_finding l JOIN reviews.review_check c ON c.id=l.check_id
              AND c.workspace_id=l.workspace_id WHERE l.finding_version_id=a.id AND l.workspace_id=a.workspace_id
              AND EXISTS (
        """ + CHECK_LEAVES + ")))";

    /** The answers of the review. One that another answer of the same review replaced is the {@code before} of that one. */
    private static final String SHOWN = """
        reviews.review_check c WHERE c.workspace_id=:workspace AND c.review_id=:review AND NOT EXISTS (
          SELECT FROM reviews.review_check n WHERE n.replaces_id=c.id AND n.workspace_id=c.workspace_id
            AND n.review_id=c.review_id)
          AND NOT EXISTS (
        """ + CHECK_LEAVES + ")\n";
    /** Each shown answer as the target of itself and of the earlier answers that it took the place of. */
    private static final String CHAIN = """
        WITH RECURSIVE chain AS (
          SELECT c.id AS target,c.id,c.replaces_id FROM
        """ + SHOWN + """
          UNION ALL
          SELECT chain.target,c.id,c.replaces_id FROM chain JOIN reviews.review_check c ON c.id=chain.replaces_id
            AND c.workspace_id=:workspace)
        """;
    /** The newest version of each Finding that the review stated, or that explains one of its answers. */
    private static final String FOUND = """
        reviews.finding f JOIN LATERAL (SELECT * FROM reviews.finding_version n
            WHERE n.workspace_id=f.workspace_id AND n.finding_id=f.id ORDER BY n.number DESC LIMIT 1) v ON true
        WHERE f.workspace_id=:workspace AND EXISTS (SELECT FROM reviews.finding_version a
          LEFT JOIN reviews.check_finding l ON l.finding_version_id=a.id AND l.workspace_id=a.workspace_id
          LEFT JOIN reviews.review_check c ON c.id=l.check_id AND c.workspace_id=l.workspace_id
          WHERE a.workspace_id=f.workspace_id AND a.finding_id=f.id AND :review IN (a.review_id,c.review_id))
          AND NOT EXISTS (
        """ + FINDING_LEAVES + ")\n";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    /** The item of the review, or empty when this workspace has no such review. */
    public List<Long> item(long workspace, UUID review) {
        return jdbc.sql("SELECT item_id FROM public.review WHERE workspace_id=:workspace AND id=:review")
                .param("workspace", workspace)
                .param("review", review)
                .query((row, _) -> row.getLong(1))
                .list();
    }

    /** The review and the item of an answer or a Finding that a person can dispute. */
    record Disputed(long item, boolean check) {}

    public List<Disputed> disputed(long workspace, UUID id) {
        return jdbc.sql("""
                SELECT item_id,true FROM reviews.review_check WHERE workspace_id=:workspace AND id=:id
                UNION ALL
                SELECT f.item_id,false FROM reviews.finding_version v JOIN reviews.finding f ON f.id=v.finding_id
                  AND f.workspace_id=v.workspace_id WHERE v.workspace_id=:workspace AND v.id=:id
                """)
                .param("workspace", workspace)
                .param("id", id)
                .query((row, _) -> new Disputed(row.getLong(1), row.getBoolean(2)))
                .list();
    }

    public boolean isOwnDispute(long workspace, UUID dispute, long account) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT FROM reviews.dispute d
                WHERE d.workspace_id=:workspace AND d.id=:dispute AND d.created_by_id=:account)
                """)
                .param("workspace", workspace)
                .param("dispute", dispute)
                .param("account", account)
                .query(Boolean.class)
                .single();
    }

    public List<Disputed> ofDispute(long workspace, UUID dispute) {
        return jdbc.sql("""
                SELECT coalesce(c.item_id,f.item_id),d.check_id IS NOT NULL FROM reviews.dispute d
                LEFT JOIN reviews.review_check c ON c.id=d.check_id AND c.workspace_id=d.workspace_id
                LEFT JOIN reviews.finding_version v ON v.id=d.finding_version_id AND v.workspace_id=d.workspace_id
                LEFT JOIN reviews.finding f ON f.id=v.finding_id AND f.workspace_id=v.workspace_id
                WHERE d.workspace_id=:workspace AND d.id=:dispute
                """)
                .param("workspace", workspace)
                .param("dispute", dispute)
                .query((row, _) -> new Disputed(row.getLong(1), row.getBoolean(2)))
                .list();
    }

    public ReviewAnswersDTO answers(long workspace, UUID review, long reader, QuoteAccess access) {
        var evidence = evidence(workspace, review, access);
        var disputes = disputes(workspace, review, reader);
        var checks = checks(workspace, review, access, evidence, disputes);
        var options = options(workspace, review);
        var open = notChecked(workspace, review);
        var criteria = read(workspace, review, """
                SELECT s.criterion_id,w.key,v.question,v.expectation,v.applies_when,k.subject_type,k.responsible_role,
                    k.answer_form,k.unit,s.complete
                FROM reviews.review_coverage s
                JOIN reviews.criterion k ON k.id=s.criterion_id AND k.workspace_id=s.workspace_id
                JOIN reviews.criterion_version v ON v.id=s.criterion_version_id AND v.workspace_id=s.workspace_id
                JOIN reviews.workflow_version_criterion w ON w.workflow_version_id=s.workflow_version_id
                  AND w.criterion_id=s.criterion_id AND w.workspace_id=s.workspace_id
                WHERE s.workspace_id=:workspace AND s.review_id=:review ORDER BY w.position
                """, row -> {
            long criterion = row.getLong(1);
            return new AskedCriterionDTO(
                    row.getString("key"),
                    row.getString("question"),
                    row.getString("expectation"),
                    row.getString("applies_when"),
                    row.getString("subject_type"),
                    row.getString("responsible_role"),
                    AnswerForm.valueOf(row.getString("answer_form")),
                    row.getString("unit"),
                    options.getOrDefault(criterion, List.of()),
                    row.getBoolean("complete"),
                    checks.getOrDefault(criterion, List.of()),
                    open.getOrDefault(criterion, List.of()));
        });
        return new ReviewAnswersDTO(criteria, findings(workspace, review, evidence, disputes));
    }

    private Map<Long, List<AnswerOptionDTO>> options(long workspace, UUID review) {
        return grouped(workspace, review, """
                SELECT s.criterion_id,o.key,o.label,o.description,o.interpretation FROM reviews.review_coverage s
                JOIN reviews.answer_option o ON o.criterion_version_id=s.criterion_version_id
                  AND o.workspace_id=s.workspace_id
                WHERE s.workspace_id=:workspace AND s.review_id=:review ORDER BY s.criterion_id,o.position
                """, row -> row.getLong(1), row -> {
            var interpretation = row.getString(5);
            return new AnswerOptionDTO(
                    row.getString(2),
                    row.getString(3),
                    row.getString(4),
                    interpretation == null ? null : Interpretation.valueOf(interpretation));
        });
    }

    private Map<Long, List<NotCheckedDTO>> notChecked(long workspace, UUID review) {
        return grouped(
                workspace,
                review,
                """
                SELECT criterion_id,CASE reason WHEN 'WITHHELD' THEN 'NOT_REVIEWED' ELSE reason END AS why,count(*)
                FROM reviews.review_not_checked WHERE workspace_id=:workspace AND review_id=:review
                GROUP BY criterion_id,why ORDER BY criterion_id,why
                """,
                row -> row.getLong(1),
                row -> new NotCheckedDTO(NotCheckedReason.valueOf(row.getString(2)), row.getInt(3)));
    }

    private Map<Long, List<RecordedCheckDTO>> checks(
            long workspace,
            UUID review,
            QuoteAccess access,
            Map<UUID, List<WorkEvidenceDTO>> evidence,
            Map<UUID, List<DisputeDTO>> disputes) {
        return grouped(workspace, review, """
                SELECT c.criterion_id,c.id,c.part_type,c.part_key,c.requirement_item_id,c.requirement_quote,c.status,c.inconclusive_reason,c.option_key,c.value,c.total,
                    c.explanation,c.recorded_at,c.ended_at,c.end_reason,
                    EXISTS (SELECT FROM reviews.evaluator_output o WHERE o.check_id=c.id AND o.workspace_id=c.workspace_id
                      AND o.evaluator='PERSON') AS person,
                    b.status AS b_status,b.option_key AS b_option,b.value AS b_value,b.total AS b_total,
                    b.end_reason AS b_end,
                    (SELECT jsonb_agg(jsonb_strip_nulls(jsonb_build_object('id',u.id,
                        'name',coalesce(u.name,a.display_name),'login',u.login,
                        'avatarUrl',nullif(u.avatar_url,''),'url',nullif(u.html_url,''))) ORDER BY u.id,a.id)
                      FROM reviews.check_person p LEFT JOIN public.provider_user u ON u.id=p.provider_user_id
                      LEFT JOIN public.account a ON a.id=p.account_id
                      WHERE p.check_id=c.id AND p.workspace_id=c.workspace_id) AS people
                FROM (SELECT * FROM
                """ + SHOWN + """
                ) c LEFT JOIN reviews.review_check b ON b.id=c.replaces_id AND b.workspace_id=c.workspace_id
                ORDER BY c.criterion_id,c.occurred_at,c.part_type,c.part_key,c.id
                """, row -> row.getLong(1), row -> {
            var id = row.getObject("id", UUID.class);
            var reason = row.getString("inconclusive_reason");
            return new RecordedCheckDTO(
                    id,
                    row.getString("part_type"),
                    row.getString("part_key"),
                    words(row, "requirement_quote", access.mayOpen(row.getObject("requirement_item_id", Long.class))),
                    AnswerStatus.valueOf(row.getString("status")),
                    reason == null ? null : InconclusiveReason.valueOf(reason),
                    row.getString("option_key"),
                    row.getBigDecimal("value"),
                    row.getBigDecimal("total"),
                    row.getString("explanation"),
                    row.getBoolean("person"),
                    row.getTimestamp("recorded_at").toInstant(),
                    instant(row, "ended_at"),
                    end(row.getString("end_reason")),
                    row.getString("b_status") == null
                            ? null
                            : new EarlierAnswerDTO(
                                    AnswerStatus.valueOf(row.getString("b_status")),
                                    row.getString("b_option"),
                                    row.getBigDecimal("b_value"),
                                    row.getBigDecimal("b_total"),
                                    end(row.getString("b_end"))),
                    people(row.getString("people")),
                    evidence.getOrDefault(id, List.of()),
                    disputes.getOrDefault(id, List.of()));
        });
    }

    private List<ConcernedPersonDTO> people(@Nullable String stored) {
        if (stored == null) return List.of();
        return json.readTree(stored)
                .valueStream()
                .map(one -> new ConcernedPersonDTO(
                        one.has("id") ? one.path("id").asLong() : null,
                        text(one, "name"),
                        text(one, "login"),
                        text(one, "avatarUrl"),
                        text(one, "url")))
                .toList();
    }

    private List<NamedPracticeDTO> practices(@Nullable String stored) {
        if (stored == null) return List.of();
        return json.readTree(stored)
                .valueStream()
                .map(one -> new NamedPracticeDTO(
                        one.required("slug").asString(), one.required("name").asString()))
                .toList();
    }

    private static @Nullable String text(JsonNode node, String key) {
        return node.path(key).asString(null);
    }

    private static @Nullable AnswerEnd end(@Nullable String stored) {
        return stored == null ? null : AnswerEnd.valueOf(stored);
    }

    /** Words of the work for a reader who can open it. A key that somebody committed shows only its form. */
    private static @Nullable String words(ResultSet row, String column, boolean open) throws SQLException {
        var words = open ? row.getString(column) : null;
        return words == null ? null : CredentialForm.withoutValues(words);
    }

    private static @Nullable Instant instant(ResultSet row, String column) throws SQLException {
        Timestamp at = row.getTimestamp(column);
        return at == null ? null : at.toInstant();
    }

    private List<WorkFindingDTO> findings(
            long workspace,
            UUID review,
            Map<UUID, List<WorkEvidenceDTO>> evidence,
            Map<UUID, List<DisputeDTO>> disputes) {
        return read(workspace, review, CHAIN + """
                SELECT f.id,v.id AS version,f.kind,v.state,v.statement,v.severity,v.explanation,
                    (SELECT jsonb_agg(jsonb_build_object('slug',p.slug,'name',n.name) ORDER BY b.ordinal)
                      FROM reviews.finding_basis b
                      JOIN public.practice_version n ON n.id=b.learning_entry_version_id AND n.workspace_id=b.workspace_id
                      JOIN practice p ON p.id=n.practice_id AND p.workspace_id=n.workspace_id
                        AND p.state <> 'DRAFT'
                      WHERE b.finding_version_id=v.id AND b.workspace_id=v.workspace_id) AS basis,
                    (SELECT jsonb_agg(jsonb_build_object('slug',p.slug,'name',n.name) ORDER BY n.name)
                      FROM reviews.finding_learning b
                      JOIN practice p ON p.id=b.learning_entry_id AND p.workspace_id=b.workspace_id
                        AND p.state <> 'DRAFT'
                      JOIN public.practice_version n ON n.id=p.current_version_id AND n.workspace_id=p.workspace_id
                      WHERE b.finding_version_id=v.id AND b.workspace_id=v.workspace_id) AS learning,
                    place.part_type,place.part_key,
                    ARRAY(SELECT DISTINCT chain.target FROM reviews.finding_version a
                      JOIN reviews.check_finding l ON l.finding_version_id=a.id AND l.workspace_id=a.workspace_id
                      JOIN chain ON chain.id=l.check_id AND (chain.id=chain.target OR v.state='WITHDRAWN')
                      WHERE a.workspace_id=f.workspace_id AND a.finding_id=f.id) AS explains
                FROM (SELECT f.workspace_id,f.id,f.kind FROM
                """ + FOUND + """
                ) f JOIN LATERAL (SELECT * FROM reviews.finding_version n WHERE n.workspace_id=f.workspace_id
                    AND n.finding_id=f.id ORDER BY n.number DESC LIMIT 1) v ON true
                LEFT JOIN LATERAL (SELECT e.part_type,e.part_key FROM reviews.finding_version a
                  JOIN reviews.evidence e ON e.finding_version_id=a.id AND e.workspace_id=a.workspace_id AND e.is_subject
                  WHERE a.workspace_id=f.workspace_id AND a.finding_id=f.id ORDER BY a.number DESC LIMIT 1) place ON true
                ORDER BY f.kind DESC,place.part_type,place.part_key,f.id
                """, row -> {
            var id = row.getObject("id", UUID.class);
            var severity = row.getString("severity");
            return new WorkFindingDTO(
                    id,
                    row.getObject("version", UUID.class),
                    FindingKind.valueOf(row.getString("kind")),
                    FindingState.valueOf(row.getString("state")),
                    row.getString("statement"),
                    severity == null ? null : FindingSeverity.valueOf(severity),
                    row.getString("explanation"),
                    practices(row.getString("basis")),
                    practices(row.getString("learning")),
                    row.getString("part_type"),
                    row.getString("part_key"),
                    Arrays.asList((UUID[]) row.getArray("explains").getArray()),
                    evidence.getOrDefault(id, List.of()),
                    disputes.getOrDefault(id, List.of()));
        });
    }

    /** Under the id of the answer or of the Finding. A withdrawn version has no evidence, so its last active one shows. */
    private Map<UUID, List<WorkEvidenceDTO>> evidence(long workspace, UUID review, QuoteAccess access) {
        return grouped(workspace, review, """
                WITH owner AS (
                  SELECT c.id AS target,c.id AS check_id,NULL::uuid AS version_id FROM
                """ + SHOWN + """
                  UNION ALL
                  SELECT f.id,NULL,(SELECT a.id FROM reviews.finding_version a WHERE a.workspace_id=f.workspace_id
                      AND a.finding_id=f.id AND EXISTS (SELECT FROM reviews.evidence e WHERE e.finding_version_id=a.id
                        AND e.workspace_id=a.workspace_id) ORDER BY a.number DESC LIMIT 1) FROM
                """ + FOUND + """
                )
                SELECT owner.target,e.kind,e.item_id,e.part_type,e.part_key,e.start_line,e.end_line,e.quote,e.search_text,
                    e.search_relation,e.searched_count
                FROM owner JOIN reviews.evidence e ON e.workspace_id=:workspace
                  AND (e.check_id=owner.check_id OR e.finding_version_id=owner.version_id)
                ORDER BY owner.target,e.ordinal
                """, row -> row.getObject(1, UUID.class), row -> {
            var item = row.getObject("item_id", Long.class);
            boolean open = access.mayOpen(item);
            var relation = row.getString("search_relation");
            return new WorkEvidenceDTO(
                    EvidenceForm.valueOf(row.getString("kind")),
                    row.getString("part_type"),
                    row.getString("part_key"),
                    row.getObject("start_line", Integer.class),
                    row.getObject("end_line", Integer.class),
                    words(row, "quote", open),
                    open,
                    access.link(item),
                    open && relation != null ? relation : words(row, "search_text", open),
                    row.getObject("searched_count", Integer.class));
        });
    }

    /** Under the id of the answer or of the Finding, also what was said against an earlier answer or version of it. */
    private Map<UUID, List<DisputeDTO>> disputes(long workspace, UUID review, long reader) {
        return grouped(workspace, review, CHAIN + """
                ,owner AS (
                  SELECT target,id AS check_id,NULL::uuid AS version_id FROM chain
                  UNION ALL
                  SELECT a.finding_id,NULL,a.id FROM reviews.finding_version a WHERE a.workspace_id=:workspace
                    AND a.finding_id IN (SELECT f.id FROM
                """ + FOUND + """
                ))
                SELECT owner.target,d.id,d.about,d.reason,d.created_by_id,a.display_name,d.created_at,d.decision,
                    d.decision_reason,d.decided_at
                FROM owner JOIN reviews.dispute d ON d.workspace_id=:workspace
                  AND (d.check_id=owner.check_id OR d.finding_version_id=owner.version_id)
                LEFT JOIN public.account a ON a.id=d.created_by_id
                LEFT JOIN public.account z ON z.id=d.decided_by_id
                WHERE a.status IS DISTINCT FROM 'DELETING' AND z.status IS DISTINCT FROM 'DELETING'
                ORDER BY owner.target,d.created_at,d.id
                """, row -> row.getObject(1, UUID.class), row -> {
            var decision = row.getString("decision");
            var writer = row.getObject("created_by_id", Long.class);
            boolean own = writer != null && writer == reader;
            return new DisputeDTO(
                    row.getObject("id", UUID.class),
                    DisputeAbout.valueOf(row.getString("about")),
                    row.getString("reason"),
                    row.getString("display_name"),
                    own,
                    row.getTimestamp("created_at").toInstant(),
                    decision == null ? null : DisputeDecision.valueOf(decision),
                    row.getString("decision_reason"),
                    instant(row, "decided_at"));
        });
    }

    private interface Of<T> {
        T row(ResultSet row) throws SQLException;
    }

    private <T> List<T> read(long workspace, UUID review, String sql, Of<T> map) {
        return jdbc.sql(sql)
                .param("workspace", workspace)
                .param("review", review)
                .query((row, _) -> map.row(row))
                .list();
    }

    private <K, T> Map<K, List<T>> grouped(long workspace, UUID review, String sql, Of<K> key, Of<T> map) {
        var all = new HashMap<K, List<T>>();
        read(
                workspace,
                review,
                sql,
                row -> all.computeIfAbsent(key.row(row), _ -> new ArrayList<>()).add(map.row(row)));
        return all;
    }
}
