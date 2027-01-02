package de.tum.cit.aet.hephaestus.reviews.checks;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.reviews.checks.Admission.Admitted;
import de.tum.cit.aet.hephaestus.reviews.checks.Admission.Decision;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Answer;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Place;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Standing;
import de.tum.cit.aet.hephaestus.reviews.evidence.ReviewEvidence;
import de.tum.cit.aet.hephaestus.reviews.evidence.ReviewEvidence.Evidence;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewCoverage;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * The Checks that answer criteria and the subjects that a Review could not check. The
 * caller has bound the workspace and holds the lock of the item, from before its first write.
 *
 * <p>A method names each exception with which it refuses, or Spring turns that exception of a repository into another.
 */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
@NamedInterface(name = "admission", propagate = false)
@OwnerScope.StoredOwnerOperation
public class CriterionChecks {
    private final JdbcClient jdbc;
    private final OwnerScope owners;
    private final JsonMapper json;
    private final ReviewCoverage coverage;
    private final ReviewEvidence sources;
    private final ResultStatements statements;

    /**
     * The run that says it.
     *
     * @param orderedAt places its Review among the Reviews of the item
     * @param told the corrections that the run got
     */
    public record By(
            long workspace,
            UUID review,
            UUID run,
            String workflow,
            long workflowVersion,
            long item,
            String version,
            Instant orderedAt,
            Set<UUID> told) {}

    public record Recorded(List<Answer> active, List<Evidence> evidence, boolean askAgain) {
        public Recorded {
            active = List.copyOf(active);
            evidence = List.copyOf(evidence);
        }
    }

    /** The historical answers keep their evidence but cannot change a later Finding. */
    public Recorded record(By by, RunAnswers answers, Instant at) throws IllegalArgumentException {
        var decision = decide(by, answers);
        coverage.record(
                by.workspace(),
                by.review(),
                by.item(),
                by.workflowVersion(),
                by.version(),
                answers.coverage().stream()
                        .map(one -> new ReviewCoverage.Question(
                                one.criterionId(),
                                one.criterionVersionId(),
                                one.complete(),
                                decision.notSelected().getOrDefault(one.criterionId(), 0)))
                        .toList());
        end(by.workspace(), decision.ended(), at);
        for (var move : decision.moved()) {
            copy(by.workspace(), move.from(), move.to(), move.place(), null, at);
            copyOutputs(by.workspace(), move.from(), move.to());
            copyPeople(by.workspace(), move.from(), move.to());
            copyClaims(by.workspace(), move.from(), move.to());
            sources.copyCheck(by.workspace(), move.from(), move.to(), null);
        }
        checks(by, answers, decision, at);
        coverage.unchecked(
                by.workspace(),
                by.review(),
                by.item(),
                decision.unchecked().stream()
                        .map(one -> {
                            var requirement = one.requirement();
                            return new ReviewCoverage.Unchecked(
                                    one.criterionId(),
                                    one.place().partType(),
                                    one.place().partKey(),
                                    requirement == null ? null : requirement.item(),
                                    requirement == null ? null : requirement.key(),
                                    one.reason(),
                                    one.correctedCheckId());
                        })
                        .toList());
        var evidence = new ArrayList<Evidence>();
        for (var one : decision.admitted()) {
            var answer = one.answer();
            ReviewEvidence.add(evidence, answer.id(), null, answer.evidence());
            if (answer.requirement() != null)
                evidence.add(new Evidence(
                        answer.id(),
                        null,
                        null,
                        answer.evidence().size(),
                        true,
                        UUID.randomUUID(),
                        answer.requirement().said()));
        }
        var active = decision.admitted().stream()
                .filter(one -> !one.history())
                .map(Admitted::answer)
                .toList();
        return new Recorded(active, evidence, decision.askAgain());
    }

    // What the run finds on the item.

    private record At(
            long criterionId,
            @Nullable String partType,
            @Nullable String partKey) {
        static At of(long criterion, Place place) {
            return new At(criterion, place.partType(), place.partKey());
        }
    }

    private Decision decide(By by, RunAnswers answers) {
        var standing = standing(by);
        var places = new HashSet<At>();
        for (var one : standing) places.add(At.of(one.criterionId(), one.place()));
        for (var one : answers.answers()) places.add(At.of(one.criterionId(), one.place()));
        for (var one : answers.coverage())
            for (var left : one.left()) places.add(At.of(one.criterionId(), left.place()));
        var later = later(by, List.copyOf(places));
        return new Admission(
                        answers,
                        by.item(),
                        by.orderedAt(),
                        by.told(),
                        standing,
                        (criterion, place) -> later.contains(At.of(criterion, place)))
                .decide();
    }

    private List<Standing> standing(By by) {
        return statements
                .bind(by, """
                SELECT c.id,c.criterion_id,c.part_type,c.part_key,c.requirement_item_id,c.requirement_key,c.subject_digest,
                    c.status,c.option_key,c.value,c.total,r.ordered_at,
                    EXISTS (SELECT FROM reviews.evaluator_output o WHERE o.workspace_id=c.workspace_id
                      AND o.check_id=c.id AND o.evaluator='PERSON') AS corrected,
                    coalesce((SELECT jsonb_agg(jsonb_build_object('item',e.item_id,'partType',e.part_type,
                        'partKey',e.part_key,'digest',e.source_digest)) FROM reviews.evidence e
                      WHERE e.workspace_id=c.workspace_id AND e.kind='LOCATION' AND e.check_id=c.id AND NOT e.is_requirement
                        AND num_nulls(e.item_id,e.part_type)=0),'[]') AS evidence
                FROM reviews.review_check c
                JOIN reviews.criterion k ON k.id=c.criterion_id AND k.workspace_id=c.workspace_id
                JOIN public.review r ON r.id=c.review_id AND r.workspace_id=c.workspace_id
                WHERE c.workspace_id=:workspace AND c.item_id=:item AND k.workflow_key=:workflow AND c.ended_at IS NULL
                """, List.of())
                .query((row, _) -> {
                    var evidence = json.readTree(row.getString("evidence"));
                    return new Standing(
                            row.getObject("id", UUID.class),
                            row.getLong("criterion_id"),
                            place(row),
                            row.getObject("requirement_item_id", Long.class),
                            row.getString("requirement_key"),
                            row.getString("subject_digest"),
                            row.getString("status"),
                            row.getString("option_key"),
                            row.getBigDecimal("value"),
                            row.getBigDecimal("total"),
                            row.getTimestamp("ordered_at").toInstant(),
                            row.getBoolean("corrected"),
                            evidence.valueStream().map(ReviewEvidence::spot).collect(Collectors.toSet()),
                            ReviewEvidence.digests(evidence));
                })
                .list();
    }

    private static Place place(ResultSet row) throws SQLException {
        return new Place(row.getString("part_type"), row.getString("part_key"));
    }

    /** The places about which a Review that was ordered later already decided: it answered, or it saw them gone. */
    private Set<At> later(By by, List<At> places) {
        return new HashSet<>(statements
                .bind(by, """
                SELECT DISTINCT p."criterionId",p."partType",p."partKey"
                FROM jsonb_to_recordset(cast(:rows AS jsonb)) AS p("criterionId" bigint,"partType" text,"partKey" text)
                JOIN reviews.review_coverage s ON s.criterion_id=p."criterionId" AND s.item_id=:item
                  AND s.workspace_id=:workspace AND s.review_id<>:review
                JOIN public.review r ON r.id=s.review_id AND r.workspace_id=s.workspace_id
                  AND r.ordered_at>cast(:orderedAt AS timestamptz)
                WHERE EXISTS (SELECT FROM reviews.review_check c WHERE c.review_id=s.review_id
                    AND c.criterion_id=s.criterion_id AND c.item_id=s.item_id AND c.workspace_id=s.workspace_id
                    AND (c.part_type,c.part_key) IS NOT DISTINCT FROM (p."partType",p."partKey"))
                  OR (s.complete AND s.not_selected=0 AND NOT EXISTS (SELECT FROM reviews.review_not_checked n
                    WHERE n.review_id=s.review_id AND n.criterion_id=s.criterion_id AND n.item_id=s.item_id
                      AND n.workspace_id=s.workspace_id AND n.reason<>'CORRECTION_STANDS'
                      AND (n.part_type,n.part_key) IS NOT DISTINCT FROM (p."partType",p."partKey")))
                """, places)
                .param("orderedAt", Timestamp.from(by.orderedAt()))
                .query((row, _) -> new At(row.getLong(1), row.getString(2), row.getString(3)))
                .list());
    }

    // The answers.

    private void end(long workspace, List<Admission.End> ended, Instant at) {
        if (ended.isEmpty()) return;
        jdbc.sql("""
                UPDATE reviews.review_check c SET ended_at=greatest(cast(:at AS timestamptz),c.recorded_at),
                    end_reason=r.reason
                FROM jsonb_to_recordset(cast(:rows AS jsonb)) AS r("check" uuid,reason text)
                WHERE c.workspace_id=:workspace AND c.id=r."check" AND c.ended_at IS NULL
                """)
                .param("workspace", workspace)
                .param("at", Timestamp.from(at))
                .param("rows", json.writeValueAsString(ended))
                .update();
    }

    private record Digested(
            Answer answer,
            @Nullable String digest,
            @Nullable UUID replaces,
            boolean history) {}

    private static final String ANSWERS = """
        FROM jsonb_to_recordset(cast(:rows AS jsonb)) AS r(answer jsonb,digest text,replaces uuid,history boolean)
        CROSS JOIN LATERAL jsonb_to_record(r.answer) AS a(id uuid,"criterionId" bigint,"criterionVersionId" bigint,
            "answerForm" text,place jsonb,requirement jsonb,status text,"inconclusiveReason" text,"optionKey" text,
            value numeric,total numeric,explanation text,"occurredAt" timestamptz,people bigint[],outputs jsonb)
        """;

    private void checks(By by, RunAnswers answers, Decision decision, Instant at) {
        var rows = decision.admitted().stream()
                .map(one -> {
                    var spot = one.answer().place().spot(by.item());
                    return new Digested(
                            one.answer(),
                            spot == null ? null : answers.digests().get(spot),
                            one.replaces(),
                            one.history());
                })
                .toList();
        if (rows.isEmpty()) return;
        statements.bind(by, """
                INSERT INTO reviews.review_check(id,workspace_id,review_id,criterion_id,criterion_version_id,item_id,
                    item_version,answer_form,part_type,part_key,subject_digest,requirement_item_id,requirement_item_version,
                    requirement_key,status,inconclusive_reason,option_key,value,total,explanation,occurred_at,
                    recorded_at,ended_at,end_reason,replaces_id)
                SELECT a.id,:workspace,:review,a."criterionId",a."criterionVersionId",:item,:itemVersion,a."answerForm",
                    a.place->>'partType',a.place->>'partKey',r.digest,
                    cast(a.requirement->'said'->>'itemId' AS bigint),a.requirement->'said'->>'version',
                    a.requirement->>'key',a.status,a."inconclusiveReason",a."optionKey",a.value,a.total,a.explanation,a."occurredAt",
                    cast(:at AS timestamptz),CASE WHEN r.history THEN cast(:at AS timestamptz) END,
                    CASE WHEN r.history THEN 'REPLACED' END,r.replaces
                """ + ANSWERS, rows).param("at", Timestamp.from(at)).update();
        // A person whom a correction took away stays away from every later answer that follows it.
        statements.write(by, """
                WITH RECURSIVE given AS (SELECT DISTINCT a.id,person
                """ + ANSWERS + """
                    CROSS JOIN LATERAL unnest(a.people) AS person),
                chain AS (
                  SELECT DISTINCT c.id AS start,c.id,c.replaces_id FROM given
                    JOIN reviews.review_check c ON c.id=given.id AND c.workspace_id=:workspace
                  UNION ALL
                  SELECT chain.start,c.id,c.replaces_id FROM chain
                    JOIN reviews.review_check c ON c.id=chain.replaces_id AND c.workspace_id=:workspace)
                INSERT INTO reviews.check_person(workspace_id,check_id,provider_user_id)
                SELECT :workspace,given.id,given.person FROM given
                WHERE NOT EXISTS (SELECT FROM chain
                  JOIN reviews.review_check old ON old.id=chain.replaces_id AND old.workspace_id=:workspace
                    AND old.end_reason='CORRECTED'
                  JOIN reviews.check_person was ON was.check_id=old.id AND was.workspace_id=:workspace
                  WHERE chain.start=given.id AND was.provider_user_id=given.person
                    AND NOT EXISTS (SELECT FROM reviews.check_person kept WHERE kept.check_id=chain.id
                      AND kept.workspace_id=:workspace AND kept.provider_user_id=given.person))
                """, rows);
        statements.write(by, """
                INSERT INTO reviews.evaluator_output(workspace_id,check_id,criterion_version_id,position,run_id,evaluator,
                    evaluator_name,evaluator_version,model_call_id,status,option_key,value,total,applies_probability,
                    confidence,probabilities)
                SELECT :workspace,a.id,a."criterionVersionId",o.position-1,:run,e.evaluator,coalesce(call.model,e.name),
                    e.version,call.id,e.status,e."optionKey",e.value,e.total,e."appliesProbability",e.confidence,
                    e.probabilities
                """ + ANSWERS + """
                CROSS JOIN LATERAL jsonb_array_elements(a.outputs) WITH ORDINALITY AS o(output,position)
                CROSS JOIN LATERAL jsonb_to_record(o.output) AS e(evaluator text,name text,version text,call text,
                    status text,"optionKey" text,value numeric,total numeric,"appliesProbability" real,confidence real,
                    probabilities real[])
                LEFT JOIN LATERAL (SELECT u.id,u.model FROM public.run_usage u WHERE u.workspace_id=:workspace
                    AND u.source_id=:run AND u.runtime_call=e.call ORDER BY u.source_attempt DESC LIMIT 1) call ON true
                """, rows);
    }

    /** What a decision puts in the place of what was disputed. */
    public sealed interface Correction {
        /** The answer of a person. It stands until the work changes or a Review brings other evidence. */
        record Answered(
                String status,
                @Nullable String inconclusiveReason,
                @Nullable String optionKey,
                @Nullable BigDecimal value,
                @Nullable BigDecimal total)
                implements Correction {}

        /** The same answer about the work of these people only, each a {@code provider_user}. */
        record About(List<Long> people) implements Correction {
            public About {
                people = List.copyOf(people);
            }
        }

        record Stated(String statement) implements Correction {}
    }

    /** The Check in force that gives the same answer as this one, which it continues. */
    public Optional<UUID> inForce(long workspace, UUID check) {
        return jdbc.sql("""
                WITH RECURSIVE later AS (
                  SELECT id,ended_at,status,option_key,value,total FROM reviews.review_check
                  WHERE workspace_id=:workspace AND id=:check
                  UNION ALL
                  SELECT c.id,c.ended_at,c.status,c.option_key,c.value,c.total FROM later
                  JOIN reviews.review_check c ON c.replaces_id=later.id AND c.workspace_id=:workspace)
                SELECT now.id FROM later now JOIN reviews.review_check was ON was.workspace_id=:workspace AND was.id=:check
                  AND (was.status,was.option_key,was.value,was.total)
                    IS NOT DISTINCT FROM (now.status,now.option_key,now.value,now.total)
                WHERE now.ended_at IS NULL
                """)
                .param("workspace", workspace)
                .param("check", check)
                .query(UUID.class)
                .optional();
    }

    public void correct(long workspace, UUID from, UUID dispute, long account, Correction correction, Instant at)
            throws IllegalArgumentException {
        var to = UUID.randomUUID();
        end(workspace, List.of(new Admission.End(from, "CORRECTED")), at);
        switch (correction) {
            case Correction.Answered answer -> {
                copy(workspace, from, to, null, answer, at);
                jdbc.sql("""
                        INSERT INTO reviews.evaluator_output(workspace_id,check_id,criterion_version_id,position,evaluator,
                            account_id,status,option_key,value,total)
                        SELECT workspace_id,id,criterion_version_id,0,'PERSON',:account,status,option_key,value,total
                        FROM reviews.review_check WHERE workspace_id=:workspace AND id=:to
                        """)
                        .param("workspace", workspace)
                        .param("to", to)
                        .param("account", account)
                        .update();
                copyPeople(workspace, from, to);
                sources.copyCheck(workspace, from, to, dispute);
            }
            case Correction.About about -> {
                copy(workspace, from, to, null, null, at);
                copyOutputs(workspace, from, to);
                int kept = jdbc.sql("""
                        INSERT INTO reviews.check_person(workspace_id,check_id,provider_user_id)
                        SELECT workspace_id,:to,provider_user_id FROM reviews.check_person
                        WHERE workspace_id=:workspace AND check_id=:from AND provider_user_id=ANY(:people)
                        """)
                        .param("workspace", workspace)
                        .param("from", from)
                        .param("to", to)
                        .param("people", about.people().toArray(Long[]::new))
                        .update();
                // A correction takes people away. It cannot make somebody else responsible.
                if (kept != about.people().size()) throw new IllegalArgumentException("invalid");
                copyClaims(workspace, from, to);
                sources.copyCheck(workspace, from, to, dispute);
            }
            case Correction.Stated _ -> throw new IllegalArgumentException("invalid");
        }
    }

    // A Check that goes on as another row.

    private void copy(
            long workspace,
            UUID from,
            UUID to,
            @Nullable Place place,
            Correction.@Nullable Answered answer,
            Instant at) {
        jdbc.sql("""
                INSERT INTO reviews.review_check(id,workspace_id,review_id,criterion_id,criterion_version_id,item_id,
                    item_version,answer_form,part_type,part_key,subject_digest,requirement_item_id,requirement_item_version,
                    requirement_key,status,inconclusive_reason,option_key,value,total,explanation,occurred_at,
                    recorded_at,replaces_id)
                SELECT :to,c.workspace_id,c.review_id,c.criterion_id,c.criterion_version_id,c.item_id,c.item_version,
                    c.answer_form,CASE WHEN m.place IS NULL THEN c.part_type ELSE m.place->>'partType' END,
                    CASE WHEN m.place IS NULL THEN c.part_key ELSE m.place->>'partKey' END,c.subject_digest,
                    c.requirement_item_id,c.requirement_item_version,c.requirement_key,
                    a.status,a.inconclusive_reason,a.option_key,a.value,a.total,a.explanation,c.occurred_at,
                    cast(:at AS timestamptz),c.id
                FROM reviews.review_check c
                CROSS JOIN (SELECT cast(:place AS jsonb) AS place,cast(:answer AS jsonb) AS answer) m
                CROSS JOIN LATERAL (
                  SELECT c.status,c.inconclusive_reason,c.option_key,c.value,c.total,c.explanation WHERE m.answer IS NULL
                  UNION ALL
                  SELECT status,"inconclusiveReason","optionKey",value,total,NULL
                  FROM jsonb_to_record(m.answer) AS r(status text,"inconclusiveReason" text,"optionKey" text,value numeric,
                    total numeric) WHERE m.answer IS NOT NULL) a
                WHERE c.workspace_id=:workspace AND c.id=:from
                """)
                .param("workspace", workspace)
                .param("from", from)
                .param("to", to)
                .param("place", place == null ? null : json.writeValueAsString(place), Types.VARCHAR)
                .param("answer", answer == null ? null : json.writeValueAsString(answer), Types.VARCHAR)
                .param("at", Timestamp.from(at))
                .update();
    }

    private void copyOutputs(long workspace, UUID from, UUID to) {
        copy(workspace, from, to, """
                INSERT INTO reviews.evaluator_output(workspace_id,check_id,criterion_version_id,position,run_id,evaluator,
                    evaluator_name,evaluator_version,model_call_id,account_id,status,option_key,value,total,
                    applies_probability,confidence,probabilities)
                SELECT workspace_id,:to,criterion_version_id,position,run_id,evaluator,evaluator_name,evaluator_version,
                    model_call_id,account_id,status,option_key,value,total,applies_probability,confidence,probabilities
                FROM reviews.evaluator_output WHERE workspace_id=:workspace AND check_id=:from
                """);
    }

    private void copyPeople(long workspace, UUID from, UUID to) {
        copy(workspace, from, to, """
                INSERT INTO reviews.check_person(workspace_id,check_id,provider_user_id,account_id)
                SELECT workspace_id,:to,provider_user_id,account_id
                FROM reviews.check_person WHERE workspace_id=:workspace AND check_id=:from
                """);
    }

    private void copyClaims(long workspace, UUID from, UUID to) {
        copy(workspace, from, to, """
                INSERT INTO reviews.check_finding(workspace_id,check_id,finding_version_id)
                SELECT workspace_id,:to,finding_version_id
                FROM reviews.check_finding WHERE workspace_id=:workspace AND check_id=:from
                """);
    }

    private void copy(long workspace, UUID from, UUID to, String insert) {
        jdbc.sql(insert)
                .param("workspace", workspace)
                .param("from", from)
                .param("to", to)
                .update();
    }

    // What later runs and pages need.

    public boolean any(long workspace, UUID review) {
        return jdbc.sql("SELECT EXISTS (SELECT FROM reviews.review_check WHERE workspace_id=? AND review_id=?)")
                .params(workspace, review)
                .query(Boolean.class)
                .single();
    }

    /** The accounts about whose work an answer of the Review says that it is not met. */
    public Set<Long> peopleOfNotMet(long workspace, UUID review) {
        owners.ofWorkspaceJob(workspace);
        return jdbc.sql("""
                SELECT DISTINCT who.account_id FROM reviews.review_check c
                JOIN reviews.answer_option o ON o.criterion_version_id=c.criterion_version_id AND o.key=c.option_key
                  AND o.workspace_id=c.workspace_id AND o.interpretation='NOT_MET'
                JOIN reviews.check_person p ON p.check_id=c.id AND p.workspace_id=c.workspace_id
                """ + AnswerPeople.ACCOUNT + """
                WHERE c.workspace_id=:workspace AND c.review_id=:review AND c.ended_at IS NULL
                  AND who.account_id IS NOT NULL
                """)
                .param("workspace", workspace)
                .param("review", review)
                .query((row, _) -> row.getLong(1))
                .set();
    }

    /**
     * What an erasure took.
     *
     * @param rows how many rows it erased or emptied, without those that go with them
     * @param items the items whose answers it erased or emptied
     * @param findings the Findings that it deleted, or of which it deleted a version
     * @param since when the first of these answers was recorded
     */
    public record Erased(int rows, Set<Long> items, Set<UUID> findings, Instant since) {
        public Erased {
            items = Set.copyOf(items);
            findings = Set.copyOf(findings);
        }
    }

    /**
     * Erases what the Reviews of these items found. A Check of other work that quotes one of them stays, without the
     * words: it is about that work. A Check that compares other work with a requirement of an erased item goes too.
     * The caller can hold work of several workspaces, so each call binds its own.
     *
     * @return empty if the Reviews found nothing
     */
    public Optional<Erased> erase(long workspace, List<Long> items) {
        var erased = new AtomicReference<@Nullable Erased>();
        owners.inWorkspaceJob(workspace, () -> erased.set(eraseRows(workspace, items)));
        return Optional.ofNullable(erased.get());
    }

    private @Nullable Erased eraseRows(long workspace, List<Long> items) {
        var said = said(jdbc.sql("""
                SELECT item_id,min(recorded_at) AS since FROM (
                  SELECT c.item_id,c.recorded_at FROM reviews.review_check c
                    WHERE c.workspace_id=:workspace AND (c.item_id IN (:items) OR c.requirement_item_id IN (:items))
                  UNION ALL SELECT f.item_id,v.recorded_at FROM reviews.finding f JOIN reviews.finding_version v
                    ON v.finding_id=f.id AND v.workspace_id=f.workspace_id
                    WHERE f.workspace_id=:workspace AND f.item_id IN (:items)
                  UNION ALL SELECT c.item_id,c.recorded_at FROM reviews.evidence e JOIN reviews.review_check c
                    ON c.id=e.check_id AND c.workspace_id=e.workspace_id
                    WHERE e.workspace_id=:workspace AND e.item_id IN (:items) AND num_nonnulls(e.quote,e.note)>0
                  UNION ALL SELECT f.item_id,v.recorded_at FROM reviews.evidence e JOIN reviews.finding_version v
                    ON v.id=e.finding_version_id AND v.workspace_id=e.workspace_id
                    JOIN reviews.finding f ON f.id=v.finding_id AND f.workspace_id=v.workspace_id
                    WHERE e.workspace_id=:workspace AND e.item_id IN (:items) AND num_nonnulls(e.quote,e.note)>0) said
                GROUP BY item_id
                """).param("workspace", workspace).param("items", items));
        var findings = jdbc.sql("SELECT id FROM reviews.finding WHERE workspace_id=:workspace AND item_id IN (:items)")
                .param("workspace", workspace)
                .param("items", items)
                .query((row, _) -> row.getObject(1, UUID.class))
                .set();
        int rows = 0;
        for (var sql : List.of(
                "DELETE FROM reviews.finding WHERE workspace_id=:workspace AND item_id IN (:items)",
                "DELETE FROM reviews.review_coverage WHERE workspace_id=:workspace AND item_id IN (:items)",
                "DELETE FROM reviews.review_check WHERE workspace_id=:workspace AND requirement_item_id IN (:items)",
                "DELETE FROM reviews.review_not_checked WHERE workspace_id=:workspace AND requirement_item_id IN (:items)",
                "UPDATE reviews.evidence SET quote=NULL,quote_before=NULL,quote_after=NULL,note=NULL"
                        + " WHERE workspace_id=:workspace AND item_id IN (:items)"
                        + " AND num_nonnulls(quote,note)>0"))
            rows += jdbc.sql(sql)
                    .param("workspace", workspace)
                    .param("items", items)
                    .update();
        return erased(rows, said, findings);
    }

    /**
     * Erases what the Reviews of items of this kind found about one person: each answer about their work alone, and
     * each Finding that explains such an answer and no answer about somebody else. An answer about several people stays
     * for the others and no longer names this one. What stays loses the words that this person wrote. The caller holds
     * the locks of {@link #itemsAbout}, because a correction copies an answer with its people under that lock.
     *
     * @param account the account of the person, if there is one
     * @param identities every provider account of the person, also one whose link ended
     * @return empty if nothing was about the person or had their words
     */
    public Optional<Erased> eraseAbout(
            long workspace, String kind, @Nullable Long account, List<PersonIdentity> identities) {
        var erased = new AtomicReference<@Nullable Erased>();
        owners.inWorkspaceJob(workspace, () -> erased.set(eraseRowsAbout(workspace, kind, account, identities)));
        return Optional.ofNullable(erased.get());
    }

    /** The person {@code p} of an answer or of a quote is the one who leaves. */
    private static final String LEAVES = " (p.account_id=cast(:account AS bigint) OR p.provider_user_id=ANY(:users)) ";
    /** The items of the kind that a Review read. */
    private static final String OF_KIND =
            " (SELECT r.item_id FROM public.review r WHERE r.workspace_id=:workspace AND r.item_kind=:kind) ";

    /** The items of this kind with an answer about the person or with their words, in the order of their locks. */
    public List<Long> itemsAbout(long workspace, String kind, @Nullable Long account, List<PersonIdentity> identities) {
        var items = new ArrayList<Long>();
        owners.inWorkspaceJob(
                workspace,
                () -> items.addAll(
                        jdbc.sql("""
                SELECT c.item_id FROM reviews.review_check c JOIN reviews.check_person p
                  ON p.check_id=c.id AND p.workspace_id=c.workspace_id
                  WHERE c.workspace_id=:workspace AND c.item_id IN""" + OF_KIND + "AND" + LEAVES + """
                UNION SELECT coalesce(c.item_id,f.item_id) FROM reviews.evidence e JOIN reviews.evidence_person p
                  ON p.evidence_id=e.id AND p.workspace_id=e.workspace_id
                  LEFT JOIN reviews.review_check c ON c.id=e.check_id AND c.workspace_id=e.workspace_id
                  LEFT JOIN reviews.finding_version v ON v.id=e.finding_version_id AND v.workspace_id=e.workspace_id
                  LEFT JOIN reviews.finding f ON f.id=v.finding_id AND f.workspace_id=v.workspace_id
                  WHERE e.workspace_id=:workspace AND coalesce(c.item_id,f.item_id) IN""" + OF_KIND + "AND" + LEAVES + "ORDER BY 1")
                                .params(leaving(workspace, kind, account, identities))
                                .query(Long.class)
                                .list()));
        return items;
    }

    private Map<String, @Nullable Object> leaving(
            long workspace, String kind, @Nullable Long account, List<PersonIdentity> identities) {
        var users = jdbc.sql("""
                SELECT u.id FROM public.provider_user_view u
                JOIN jsonb_to_recordset(cast(:identities AS jsonb)) AS i("serverId" bigint,subject text,"teamId" text)
                  ON i."serverId"=u.server_id AND i.subject=u.provider_user_key
                    AND coalesce(i."teamId",'')=u.provider_team_id
                """)
                .param("identities", json.writeValueAsString(identities))
                .query(Long.class)
                .list();
        var bound = new HashMap<String, @Nullable Object>();
        bound.put("workspace", workspace);
        bound.put("kind", kind);
        bound.put("account", account);
        bound.put("users", users.toArray(Long[]::new));
        return bound;
    }

    private @Nullable Erased eraseRowsAbout(
            long workspace, String kind, @Nullable Long account, List<PersonIdentity> identities) {
        var bound = leaving(workspace, kind, account, identities);
        var alone = jdbc.sql("""
                SELECT c.id FROM reviews.review_check c
                WHERE c.workspace_id=:workspace AND c.item_id IN""" + OF_KIND + """
                  AND EXISTS (SELECT FROM reviews.check_person p WHERE p.check_id=c.id
                    AND p.workspace_id=c.workspace_id AND""" + LEAVES + """
                  ) AND NOT EXISTS (SELECT FROM reviews.check_person p WHERE p.check_id=c.id
                    AND p.workspace_id=c.workspace_id AND""" + LEAVES + "IS NOT TRUE)")
                .params(bound)
                .query(UUID.class)
                .list();
        bound.put("alone", alone.toArray(UUID[]::new));
        var findings = new HashSet<>(jdbc.sql("""
                SELECT DISTINCT v.finding_id FROM reviews.check_finding l
                JOIN reviews.finding_version v ON v.id=l.finding_version_id AND v.workspace_id=l.workspace_id
                WHERE l.workspace_id=:workspace AND l.check_id=ANY(:alone)
                  AND NOT EXISTS (SELECT FROM reviews.finding_version o
                    JOIN reviews.check_finding k ON k.finding_version_id=o.id AND k.workspace_id=o.workspace_id
                    JOIN reviews.check_person p ON p.check_id=k.check_id AND p.workspace_id=k.workspace_id
                    WHERE o.finding_id=v.finding_id AND o.workspace_id=v.workspace_id
                      AND""" + LEAVES + "IS NOT TRUE)")
                .params(bound)
                .query((row, _) -> row.getObject(1, UUID.class))
                .set());
        bound.put("findings", findings.toArray(UUID[]::new));
        // A Finding that stays for somebody else loses what it said for this person alone.
        var versions = jdbc.sql("""
                SELECT DISTINCT v.id,v.finding_id FROM reviews.check_finding l
                JOIN reviews.finding_version v ON v.id=l.finding_version_id AND v.workspace_id=l.workspace_id
                WHERE l.workspace_id=:workspace AND l.check_id=ANY(:alone) AND v.finding_id<>ALL(:findings)
                  AND NOT EXISTS (SELECT FROM reviews.check_finding k
                    JOIN reviews.check_person p ON p.check_id=k.check_id AND p.workspace_id=k.workspace_id
                    WHERE k.finding_version_id=v.id AND k.workspace_id=v.workspace_id
                      AND""" + LEAVES + "IS NOT TRUE)")
                .params(bound)
                .query((row, _) -> Map.entry(row.getObject(1, UUID.class), row.getObject(2, UUID.class)))
                .list();
        bound.put("versions", versions.stream().map(Map.Entry::getKey).toArray(UUID[]::new));
        findings.addAll(versions.stream().map(Map.Entry::getValue).toList());
        var quotes = jdbc.sql("""
                SELECT e.id FROM reviews.evidence e
                LEFT JOIN reviews.review_check c ON c.id=e.check_id AND c.workspace_id=e.workspace_id
                LEFT JOIN reviews.finding_version v ON v.id=e.finding_version_id AND v.workspace_id=e.workspace_id
                LEFT JOIN reviews.finding f ON f.id=v.finding_id AND f.workspace_id=v.workspace_id
                WHERE e.workspace_id=:workspace AND num_nonnulls(e.quote,e.note)>0
                  AND coalesce(c.item_id,f.item_id) IN""" + OF_KIND + """
                  AND EXISTS (SELECT FROM reviews.evidence_person p WHERE p.evidence_id=e.id
                    AND p.workspace_id=e.workspace_id AND""" + LEAVES + ")")
                .params(bound)
                .query(UUID.class)
                .list();
        bound.put("quotes", quotes.toArray(UUID[]::new));
        var said = said(jdbc.sql("""
                SELECT item_id,min(recorded_at) AS since FROM (
                  SELECT c.item_id,c.recorded_at FROM reviews.review_check c
                    WHERE c.workspace_id=:workspace AND (c.item_id IN""" + OF_KIND + """
                      AND EXISTS (SELECT FROM reviews.check_person p WHERE p.check_id=c.id
                        AND p.workspace_id=c.workspace_id AND""" + LEAVES + """
                      ) OR c.id IN (SELECT e.check_id FROM reviews.evidence e
                        WHERE e.workspace_id=:workspace AND e.id=ANY(:quotes)))
                  UNION ALL SELECT f.item_id,v.recorded_at FROM reviews.finding f JOIN reviews.finding_version v
                    ON v.finding_id=f.id AND v.workspace_id=f.workspace_id
                    WHERE f.workspace_id=:workspace AND (f.id=ANY(:findings)
                      OR v.id IN (SELECT e.finding_version_id FROM reviews.evidence e
                        WHERE e.workspace_id=:workspace AND e.id=ANY(:quotes)))) said
                GROUP BY item_id
                """).params(bound));
        int rows = 0;
        for (var sql : List.of(
                "UPDATE reviews.evidence SET quote=NULL,quote_before=NULL,quote_after=NULL,note=NULL"
                        + " WHERE workspace_id=:workspace AND id=ANY(:quotes)",
                "DELETE FROM reviews.finding WHERE workspace_id=:workspace AND id=ANY(:findings)",
                "DELETE FROM reviews.finding_version WHERE workspace_id=:workspace AND id=ANY(:versions)",
                "DELETE FROM reviews.review_check WHERE workspace_id=:workspace AND id=ANY(:alone)",
                "DELETE FROM reviews.check_person p USING reviews.review_check c WHERE c.id=p.check_id"
                        + " AND c.workspace_id=p.workspace_id AND p.workspace_id=:workspace AND c.item_id IN" + OF_KIND
                        + "AND" + LEAVES)) rows += jdbc.sql(sql).params(bound).update();
        return erased(rows, said, findings);
    }

    private static Map<Long, Instant> said(JdbcClient.StatementSpec statement) {
        return statement
                .query((row, _) -> Map.entry(
                        row.getLong("item_id"), row.getTimestamp("since").toInstant()))
                .list()
                .stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    private static @Nullable Erased erased(int rows, Map<Long, Instant> said, Set<UUID> findings) {
        // A coverage without an answer says nothing that somebody could have read.
        return rows == 0
                ? null
                : new Erased(
                        rows,
                        said.keySet(),
                        findings,
                        said.values().stream().min(Instant::compareTo).orElse(Instant.EPOCH));
    }

    /** Those of these Reviews that answered a question or said that they could not. */
    public Set<UUID> holding(long workspace, List<UUID> reviews) {
        var holding = new HashSet<UUID>();
        owners.inWorkspaceJob(
                workspace,
                () -> holding.addAll(jdbc.sql("""
                SELECT DISTINCT review_id FROM reviews.review_coverage
                WHERE workspace_id=:workspace AND review_id IN (:reviews)
                """)
                        .param("workspace", workspace)
                        .param("reviews", reviews)
                        .query(UUID.class)
                        .list()));
        return holding;
    }

    /**
     * Erases what this Review answered, and each Finding about this version of the item, also one that a person
     * corrected. What was said about another version stays. The caller holds the lock of the item.
     *
     * @return since when it was said, or empty if the Review said nothing
     */
    public Optional<Instant> eraseVersion(long workspace, long item, UUID review, String version) {
        var since = new AtomicReference<@Nullable Instant>();
        owners.inWorkspaceJob(workspace, () -> {
            since.set(jdbc.sql("""
                    SELECT min(recorded_at) FROM (
                      SELECT recorded_at FROM reviews.review_check WHERE workspace_id=:workspace AND review_id=:review
                      UNION ALL SELECT v.recorded_at FROM reviews.finding f JOIN reviews.finding_version v
                        ON v.finding_id=f.id AND v.workspace_id=f.workspace_id
                        WHERE f.workspace_id=:workspace AND f.item_id=:item AND v.item_version=:version) said
                    """)
                    .param("workspace", workspace)
                    .param("item", item)
                    .param("review", review)
                    .param("version", version)
                    .query((row, _) -> row.getTimestamp(1))
                    .optional()
                    .map(Timestamp::toInstant)
                    .orElse(null));
            jdbc.sql("""
                    DELETE FROM reviews.finding_version v USING reviews.finding f
                    WHERE f.id=v.finding_id AND f.workspace_id=v.workspace_id AND f.workspace_id=:workspace
                      AND f.item_id=:item AND v.item_version=:version
                    """)
                    .param("workspace", workspace)
                    .param("item", item)
                    .param("version", version)
                    .update();
            jdbc.sql("""
                    DELETE FROM reviews.finding f WHERE f.workspace_id=:workspace AND f.item_id=:item
                      AND NOT EXISTS (SELECT FROM reviews.finding_version v WHERE v.finding_id=f.id
                        AND v.workspace_id=f.workspace_id)
                    """).param("workspace", workspace).param("item", item).update();
            jdbc.sql("DELETE FROM reviews.review_coverage WHERE workspace_id=:workspace AND review_id=:review")
                    .param("workspace", workspace)
                    .param("review", review)
                    .update();
        });
        return Optional.ofNullable(since.get());
    }

    /** What somebody or a Review said about the item of {@code r} after {@code :cutoff}. */
    public static final String SAID_LATER = """
        EXISTS (SELECT FROM reviews.review_check z WHERE z.workspace_id=:workspaceId AND z.item_id=r.item_id
          AND (z.recorded_at>:cutoff OR EXISTS (SELECT FROM reviews.dispute y WHERE y.workspace_id=z.workspace_id
            AND y.check_id=z.id AND greatest(y.created_at,y.decided_at)>:cutoff)))
        OR EXISTS (SELECT FROM reviews.finding x JOIN reviews.finding_version z ON z.finding_id=x.id
            AND z.workspace_id=x.workspace_id WHERE x.workspace_id=:workspaceId AND x.item_id=r.item_id
          AND (z.recorded_at>:cutoff OR EXISTS (SELECT FROM reviews.dispute y WHERE y.workspace_id=z.workspace_id
            AND y.finding_version_id=z.id AND greatest(y.created_at,y.decided_at)>:cutoff)
            OR EXISTS (SELECT FROM public.finding_response y WHERE y.workspace_id=z.workspace_id
              AND y.finding_id=z.id AND y.created_at>:cutoff)))
        """;
    /**
     * The items {@code r} whose history ended. An item stays as a whole, so one with a check of the earlier model stays
     * too: that check goes before it.
     */
    private static final String EXPIRED = """
        SELECT r.item_id FROM (
          SELECT item_id FROM reviews.review_coverage WHERE workspace_id=:workspaceId
          UNION SELECT item_id FROM reviews.finding WHERE workspace_id=:workspaceId) r
        WHERE NOT EXISTS (SELECT FROM public.item_event_view e WHERE e.workspace_id=:workspaceId AND e.item_id=r.item_id
            AND e.recorded_at>:cutoff)
          AND NOT EXISTS (SELECT FROM public.review q WHERE q.workspace_id=:workspaceId AND q.item_id=r.item_id
            AND (q.completed_at IS NULL OR q.completed_at>:cutoff))
          AND r.item_id<>ALL(CAST(:active AS bigint[]))
          AND NOT EXISTS (SELECT FROM public.review_check o WHERE o.workspace_id=:workspaceId AND o.item_id=r.item_id)
          AND NOT (
        """ + SAID_LATER + ")";

    /**
     * The next items whose Checks and Findings retention deletes. Repeat it under the locks.
     *
     * @param active the items that feedback or an answer keeps
     */
    public List<Long> expired(long workspace, Instant cutoff, Set<Long> active, int limit) {
        return expired(workspace, cutoff, active, " ORDER BY r.item_id LIMIT " + limit, List.of());
    }

    public List<Long> stillExpired(long workspace, Instant cutoff, Set<Long> active, List<Long> items) {
        return expired(workspace, cutoff, active, " AND r.item_id IN (:items)", items);
    }

    private List<Long> expired(long workspace, Instant cutoff, Set<Long> active, String which, List<Long> items) {
        return jdbc.sql(EXPIRED + which)
                .param("workspaceId", workspace)
                .param("cutoff", Timestamp.from(cutoff))
                .param("active", active.toArray(Long[]::new))
                .param("items", items)
                .query((row, _) -> row.getLong(1))
                .list();
    }

    /** The Reviews that wrote about these items, in the order in which a writer locks them. */
    public List<UUID> reviewsOf(long workspace, List<Long> items) {
        return jdbc.sql("""
                SELECT id FROM (
                  SELECT review_id AS id FROM reviews.review_coverage WHERE workspace_id=:workspace AND item_id IN (:items)
                  UNION SELECT v.review_id FROM reviews.finding f JOIN reviews.finding_version v ON v.finding_id=f.id
                    AND v.workspace_id=f.workspace_id WHERE f.workspace_id=:workspace AND f.item_id IN (:items)) wrote
                WHERE id IS NOT NULL ORDER BY id
                """)
                .param("workspace", workspace)
                .param("items", items)
                .query((row, _) -> row.getObject("id", UUID.class))
                .list();
    }

    /** Deletes the history of these items. What other work quotes of them belongs to the history of that work. */
    public void deleteHistory(long workspace, List<Long> items) {
        for (var table : List.of("finding", "review_coverage"))
            jdbc.sql("DELETE FROM reviews." + table + " WHERE workspace_id=:workspace AND item_id IN (:items)")
                    .param("workspace", workspace)
                    .param("items", items)
                    .update();
    }

    /** Before the Reviews of the workspace, which take their Checks with them. A Finding belongs to its item alone. */
    public void deleteFindings(long workspace) {
        owners.inWorkspaceJob(
                workspace,
                () -> jdbc.sql("DELETE FROM reviews.finding WHERE workspace_id=:workspace")
                        .param("workspace", workspace)
                        .update());
    }
}
