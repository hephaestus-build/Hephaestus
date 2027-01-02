package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import de.tum.cit.aet.hephaestus.reviews.checks.AnswerPeople;
import de.tum.cit.aet.hephaestus.reviews.checks.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.QuotesInText;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.AnswerEnd;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.AnswerOptionDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.AnswerStatus;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.AskedCriterionDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.ConcernedPersonDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.DisputeAbout;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.DisputeDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.DisputeDecision;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.EarlierAnswerDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.EvidenceForm;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.EvidenceSide;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.FindingKind;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.FindingSeverity;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.FindingState;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.InconclusiveReason;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.Interpretation;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.NamedPracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.NewerFindingDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.NotCheckedDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.NotCheckedReason;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.RecordedCheckDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.WorkEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.WorkFindingDTO;
import de.tum.cit.aet.hephaestus.reviews.workflows.contract.AnswerForm;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Reads what one review answered and concluded. Its caller decides who may read the work that the review is about. */
@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
class ReviewAnswersRepository {
    /** The answers of the review. One that another answer of the same review replaced is the {@code before} of that one. */
    private static final String SHOWN = """
        reviews.review_check c WHERE c.workspace_id=:workspace AND c.review_id=:review AND NOT EXISTS (
          SELECT FROM reviews.review_check n WHERE n.replaces_id=c.id AND n.workspace_id=c.workspace_id
            AND n.review_id=c.review_id)
          AND NOT EXISTS (
        """ + AnswerPeople.CHECK_LEAVES + ")\n";
    /** Each shown answer as the target of itself and of the earlier answers that it took the place of. */
    private static final String CHAIN = """
        WITH RECURSIVE chain AS (
          SELECT c.id AS target,c.id,c.replaces_id FROM
        """ + SHOWN + """
          UNION ALL
          SELECT chain.target,c.id,c.replaces_id FROM chain JOIN reviews.review_check c ON c.id=chain.replaces_id
            AND c.workspace_id=:workspace)
        """;
    /**
     * Each Finding of the review with its version of that time. What a person decided has no review: it belongs to the one
     * that said the version before. A withdrawn version has no evidence, so {@code proof_id} is the last one that has.
     */
    private static final String FOUND = """
        (SELECT f.id,v.id AS version_id,v.number,now.id AS now_id,proof.id AS proof_id FROM reviews.finding f
        JOIN LATERAL (SELECT n.id,n.number FROM reviews.finding_version n
            WHERE n.workspace_id=f.workspace_id AND n.finding_id=f.id AND :review=(
              SELECT a.review_id FROM reviews.finding_version a WHERE a.workspace_id=n.workspace_id
                AND a.finding_id=n.finding_id AND a.number<=n.number AND a.review_id IS NOT NULL
              ORDER BY a.number DESC LIMIT 1)
            ORDER BY n.number DESC LIMIT 1) v ON true
        JOIN LATERAL (SELECT n.id FROM reviews.finding_version n
            WHERE n.workspace_id=f.workspace_id AND n.finding_id=f.id ORDER BY n.number DESC LIMIT 1) now ON true
        LEFT JOIN LATERAL (SELECT n.id FROM reviews.finding_version n
            WHERE n.workspace_id=f.workspace_id AND n.finding_id=f.id AND n.number<=v.number AND EXISTS (
              SELECT FROM reviews.evidence e WHERE e.finding_version_id=n.id AND e.workspace_id=n.workspace_id)
            ORDER BY n.number DESC LIMIT 1) proof ON true
        WHERE f.workspace_id=:workspace AND f.item_id=(SELECT r.item_id FROM public.review r
            WHERE r.workspace_id=:workspace AND r.id=:review) AND NOT EXISTS (
        """ + AnswerPeople.FINDING_LEAVES + ")) found\n";

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final QuotesInText quotes;

    /** The item of the review, or empty when this workspace has no such review. */
    public List<Long> item(long workspace, UUID review) {
        return jdbc.sql("SELECT r.item_id FROM public.review r WHERE r.workspace_id=:workspace AND r.id=:review AND "
                        + BoardAudience.REVIEW_R)
                .param("workspace", workspace)
                .param("review", review)
                .query((row, _) -> row.getLong(1))
                .list();
    }

    /** The review and the item of an answer or a Finding that a person can dispute. */
    record Disputed(long item, boolean check) {}

    /** A correction belongs to the last examination of the Finding, just as on its answer page. */
    private static final String FINDING_REVIEW = """
        (SELECT x.review_id FROM reviews.finding_version x
         WHERE x.workspace_id=v.workspace_id AND x.finding_id=v.finding_id AND x.number<=v.number
           AND x.review_id IS NOT NULL ORDER BY x.number DESC LIMIT 1)
        """;

    public List<Disputed> disputed(long workspace, UUID id) {
        return jdbc.sql("""
                SELECT c.item_id,true FROM reviews.review_check c
                JOIN public.review r ON r.workspace_id=c.workspace_id AND r.id=c.review_id
                WHERE c.workspace_id=:workspace AND c.id=:id AND\s""" + BoardAudience.REVIEW_R + """

                UNION ALL
                SELECT f.item_id,false FROM reviews.finding_version v JOIN reviews.finding f ON f.id=v.finding_id
                  AND f.workspace_id=v.workspace_id
                JOIN public.review r ON r.workspace_id=v.workspace_id AND r.id=""" + FINDING_REVIEW + """
                WHERE v.workspace_id=:workspace AND v.id=:id AND\s""" + BoardAudience.REVIEW_R)
                .param("workspace", workspace)
                .param("id", id)
                .query((row, _) -> new Disputed(row.getLong(1), row.getBoolean(2)))
                .list();
    }

    /** Who wrote the reason of a dispute, and who wrote the reason of its decision. */
    record Writers(@Nullable Long author, @Nullable Long decider) {}

    public Map<UUID, Writers> writers(long workspace, Collection<UUID> disputes) {
        if (disputes.isEmpty()) return Map.of();
        return jdbc
                .sql("""
                SELECT d.id,d.created_by_id,d.decided_by_id FROM reviews.dispute d
                WHERE d.workspace_id=:workspace AND d.id IN (:disputes)
                """)
                .param("workspace", workspace)
                .param("disputes", disputes)
                .query((row, _) -> Map.entry(
                        row.getObject("id", UUID.class),
                        new Writers(
                                row.getObject("created_by_id", Long.class),
                                row.getObject("decided_by_id", Long.class))))
                .list()
                .stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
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
                JOIN public.review r ON r.workspace_id=d.workspace_id AND r.id=coalesce(c.review_id,
                """ + FINDING_REVIEW + """
                )
                WHERE d.workspace_id=:workspace AND d.id=:dispute AND\s""" + BoardAudience.REVIEW_R)
                .param("workspace", workspace)
                .param("dispute", dispute)
                .query((row, _) -> new Disputed(row.getLong(1), row.getBoolean(2)))
                .list();
    }

    /** What a decision corrects: this version, or the disputed one. Empty when it is not about the same Finding. */
    record Stated(UUID version, String statement) {}

    public Optional<Stated> stated(long workspace, UUID dispute, @Nullable UUID seen) {
        return jdbc.sql("""
                SELECT v.id,v.statement FROM reviews.dispute d
                JOIN reviews.finding_version s ON s.id=d.finding_version_id AND s.workspace_id=d.workspace_id
                JOIN reviews.finding_version v ON v.finding_id=s.finding_id AND v.workspace_id=s.workspace_id
                  AND v.id=coalesce(CAST(:seen AS uuid),s.id)
                WHERE d.workspace_id=:workspace AND d.id=:dispute
                """)
                .param("workspace", workspace)
                .param("dispute", dispute)
                .param("seen", seen, Types.OTHER)
                .query((row, _) -> new Stated(row.getObject(1, UUID.class), row.getString(2)))
                .optional();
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
        return new ReviewAnswersDTO(criteria, findings(workspace, review, access, evidence, disputes));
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
                SELECT criterion_id,why,sum(subjects) FROM (
                  SELECT criterion_id,CASE reason WHEN 'WITHHELD' THEN 'NOT_REVIEWED' ELSE reason END AS why,1 AS subjects
                  FROM reviews.review_not_checked WHERE workspace_id=:workspace AND review_id=:review
                  UNION ALL
                  SELECT criterion_id,'NOT_SELECTED',not_selected FROM reviews.review_coverage
                  WHERE workspace_id=:workspace AND review_id=:review AND not_selected>0) open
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
                SELECT c.criterion_id,c.id,c.part_type,c.part_key,c.requirement_item_id,
                    measured.quote AS requirement,measured.connection_id AS requirement_connection_id,
                    c.status,c.inconclusive_reason,c.option_key,c.value,c.total,
                    c.explanation,c.recorded_at,c.ended_at,c.end_reason,
                    EXISTS (SELECT FROM reviews.evaluator_output o WHERE o.check_id=c.id AND o.workspace_id=c.workspace_id
                      AND o.evaluator='PERSON') AS person,
                    b.status AS b_status,b.option_key AS b_option,b.value AS b_value,b.total AS b_total,
                    b.end_reason AS b_end,
                    (SELECT o.label FROM reviews.answer_option o WHERE o.criterion_version_id=b.criterion_version_id
                      AND o.key=b.option_key AND o.workspace_id=b.workspace_id) AS b_label,
                    (SELECT jsonb_agg(jsonb_strip_nulls(jsonb_build_object('id',u.id,
                        'name',coalesce(u.name,a.display_name),'login',u.login,
                        'avatarUrl',nullif(u.avatar_url,''),'url',nullif(u.html_url,''))) ORDER BY u.id,a.account_id)
                      FROM reviews.check_person p LEFT JOIN public.provider_user_view u ON u.id=p.provider_user_id
                      LEFT JOIN public.account_view a ON a.account_id=p.account_id
                      WHERE p.check_id=c.id AND p.workspace_id=c.workspace_id) AS people
                FROM (SELECT * FROM
                """ + SHOWN + """
                ) c LEFT JOIN reviews.review_check b ON b.id=c.replaces_id AND b.workspace_id=c.workspace_id
                LEFT JOIN reviews.evidence measured ON measured.workspace_id=c.workspace_id AND measured.check_id=c.id
                  AND measured.is_requirement
                ORDER BY c.criterion_id,c.occurred_at,c.part_type,c.part_key,c.id
                """, row -> row.getLong(1), row -> {
            var id = row.getObject("id", UUID.class);
            var reason = row.getString("inconclusive_reason");
            return new RecordedCheckDTO(
                    id,
                    row.getString("part_type"),
                    row.getString("part_key"),
                    requirement(row, access),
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
                                    row.getString("b_label"),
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

    static @Nullable String requirement(ResultSet row, QuoteAccess access) throws SQLException {
        return words(
                row,
                "requirement",
                access.mayQuote(
                        row.getObject("requirement_item_id", Long.class),
                        row.getObject("requirement_connection_id", Long.class)));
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
            QuoteAccess access,
            Map<UUID, List<WorkEvidenceDTO>> evidence,
            Map<UUID, List<DisputeDTO>> disputes) {
        var versions = read(
                        workspace,
                        review,
                        "SELECT found.version_id,found.now_id FROM " + FOUND,
                        row -> List.of(row.getObject(1, UUID.class), row.getObject(2, UUID.class)))
                .stream()
                .flatMap(List::stream)
                .toList();
        var visible = quotes.ofEach(workspace, versions, access);
        return read(workspace, review, CHAIN + """
                SELECT v.finding_id AS id,v.id AS version,v.kind,v.state,v.statement,v.severity,v.explanation,
                    now.id AS now_version,now.state AS now_state,now.statement AS now_statement,
                    (SELECT jsonb_agg(jsonb_build_object('slug',e.key,'name',n.name) ORDER BY b.ordinal)
                      FROM reviews.finding_basis b
                      JOIN public.learning_entry_version_view n ON n.id=b.learning_entry_version_id
                        AND n.workspace_id=b.workspace_id
                      JOIN public.learning_entry_view e ON e.id=n.learning_entry_id AND e.workspace_id=n.workspace_id
                      WHERE b.finding_version_id=v.id AND b.workspace_id=v.workspace_id) AS basis,
                    (SELECT jsonb_agg(jsonb_build_object('slug',e.key,'name',n.name) ORDER BY n.name)
                      FROM reviews.finding_learning b
                      JOIN public.learning_entry_view e ON e.id=b.learning_entry_id AND e.workspace_id=b.workspace_id
                      JOIN public.learning_entry_version_view n ON n.id=b.learning_entry_version_id AND n.workspace_id=b.workspace_id
                      WHERE b.finding_version_id=v.id AND b.workspace_id=v.workspace_id) AS learning,
                    place.part_type,place.part_key,
                    ARRAY(SELECT DISTINCT chain.target FROM reviews.finding_version a
                      JOIN reviews.check_finding l ON l.finding_version_id=a.id AND l.workspace_id=a.workspace_id
                      JOIN chain ON chain.id=l.check_id AND (chain.id=chain.target OR v.state='WITHDRAWN')
                      WHERE a.workspace_id=v.workspace_id AND a.finding_id=v.finding_id AND a.number<=v.number) AS explains
                FROM
                """ + FOUND + """
                JOIN reviews.finding_version v ON v.id=found.version_id AND v.workspace_id=:workspace
                LEFT JOIN reviews.finding_version now ON now.id=found.now_id AND now.workspace_id=:workspace
                  AND now.id<>v.id
                LEFT JOIN reviews.evidence place ON place.finding_version_id=found.proof_id
                  AND place.workspace_id=:workspace AND place.is_subject
                ORDER BY v.kind DESC,place.part_type,place.part_key,v.finding_id
                """, row -> {
            var id = row.getObject("id", UUID.class);
            var version = row.getObject("version", UUID.class);
            var words = Objects.requireNonNull(visible.get(version));
            var statement = row.getString("statement");
            var explanation = row.getString("explanation");
            var severity = row.getString("severity");
            return new WorkFindingDTO(
                    id,
                    version,
                    newer(row, visible),
                    FindingKind.valueOf(row.getString("kind")),
                    FindingState.valueOf(row.getString("state")),
                    words.shown(statement),
                    words.hides(statement),
                    severity == null ? null : FindingSeverity.valueOf(severity),
                    explanation == null ? null : words.shown(explanation),
                    practices(row.getString("basis")),
                    practices(row.getString("learning")),
                    row.getString("part_type"),
                    row.getString("part_key"),
                    Arrays.asList((UUID[]) row.getArray("explains").getArray()),
                    evidence.getOrDefault(id, List.of()),
                    disputes.getOrDefault(id, List.of()));
        });
    }

    private static @Nullable NewerFindingDTO newer(ResultSet row, Map<UUID, QuotesInText.Words> visible)
            throws SQLException {
        var version = row.getObject("now_version", UUID.class);
        if (version == null) return null;
        var words = Objects.requireNonNull(visible.get(version));
        var statement = row.getString("now_statement");
        return new NewerFindingDTO(
                version,
                FindingState.valueOf(row.getString("now_state")),
                words.shown(statement),
                words.hides(statement));
    }

    /** Under the id of the answer or of the Finding. */
    private Map<UUID, List<WorkEvidenceDTO>> evidence(long workspace, UUID review, QuoteAccess access) {
        record Placed(UUID target, @Nullable Long item, Function<@Nullable String, WorkEvidenceDTO> linked) {}
        var placed = read(workspace, review, """
                WITH owner AS (
                  SELECT c.id AS target,c.id AS check_id,NULL::uuid AS version_id FROM
                """ + SHOWN + """
                  UNION ALL
                  SELECT found.id,NULL,found.proof_id FROM
                """ + FOUND + """
                )
                SELECT owner.target,e.kind,e.item_id,e.connection_id,e.part_type,e.part_key,e.start_line,e.end_line,e.quote,e.quoted,e.search_text,
                    e.search_relation,e.searched_count,e.version,e.side,
                    r.item_kind,e.item_id=r.item_id AS own
                FROM owner JOIN reviews.evidence e ON e.workspace_id=:workspace AND NOT e.is_requirement
                  AND (e.check_id=owner.check_id OR e.finding_version_id=owner.version_id)
                JOIN public.review r ON r.workspace_id=e.workspace_id AND r.id=:review
                ORDER BY owner.target,e.ordinal
                """, row -> {
            var target = row.getObject(1, UUID.class);
            var item = row.getObject("item_id", Long.class);
            var kind = EvidenceForm.valueOf(row.getString("kind"));
            // Where it is and what was looked for can say as much as the words.
            if (!access.mayQuote(item, row.getObject("connection_id", Long.class)))
                return new Placed(
                        target,
                        item,
                        link -> new WorkEvidenceDTO(
                                kind, false, null, null, null, null, null, null, null, false, false, link, null, null));
            var own = row.getBoolean("own");
            var pin = row.getString("version");
            // The page addresses the reviewed source by its provider revision. Linked parts have their own revisions.
            var version =
                    own && pin != null ? new ItemVersion(pin, null).provider().value() : pin;
            var side = row.getString("side") == null ? null : EvidenceSide.valueOf(row.getString("side"));
            var partType = row.getString("part_type");
            var partKey = row.getString("part_key");
            var from = row.getObject("start_line", Integer.class);
            var to = row.getObject("end_line", Integer.class);
            var quote = words(row, "quote", true);
            var erased = row.getBoolean("quoted") && row.getString("quote") == null;
            var relation = row.getString("search_relation");
            var searchedFor = relation == null ? words(row, "search_text", true) : relation;
            var count = row.getObject("searched_count", Integer.class);
            return new Placed(
                    target,
                    item,
                    link -> new WorkEvidenceDTO(
                            kind,
                            own,
                            version,
                            side,
                            partType,
                            partKey,
                            from,
                            to,
                            quote,
                            erased,
                            true,
                            link,
                            searchedFor,
                            count));
        });
        var links = access.links(
                placed.stream().map(Placed::item).filter(Objects::nonNull).collect(Collectors.toSet()));
        var all = new HashMap<UUID, List<WorkEvidenceDTO>>();
        for (var one : placed)
            all.computeIfAbsent(one.target(), _ -> new ArrayList<>())
                    .add(one.linked().apply(one.item() == null ? null : links.get(one.item())));
        return all;
    }

    /** Under the id of the answer or of the Finding, also what was said against an earlier answer or version of it. What
     * was said against a later version belongs to the later review. */
    private Map<UUID, List<DisputeDTO>> disputes(long workspace, UUID review, long reader) {
        return grouped(workspace, review, CHAIN + """
                ,owner AS (
                  SELECT target,id AS check_id,NULL::uuid AS version_id FROM chain
                  UNION ALL
                  SELECT a.finding_id,NULL,a.id FROM
                """ + FOUND + """
                  JOIN reviews.finding_version a ON a.finding_id=found.id AND a.workspace_id=:workspace
                    AND a.number<=found.number
                )
                SELECT owner.target,d.id,d.about,d.reason,d.created_by_id,a.display_name,d.created_at,d.decision,
                    d.decision_reason,d.decided_at
                FROM owner JOIN reviews.dispute d ON d.workspace_id=:workspace
                  AND (d.check_id=owner.check_id OR d.finding_version_id=owner.version_id)
                LEFT JOIN public.account_view a ON a.account_id=d.created_by_id
                LEFT JOIN public.account_view z ON z.account_id=d.decided_by_id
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
