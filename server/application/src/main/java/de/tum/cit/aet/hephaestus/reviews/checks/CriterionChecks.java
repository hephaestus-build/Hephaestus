package de.tum.cit.aet.hephaestus.reviews.checks;

import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Spot;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.reviews.checks.Admission.Admitted;
import de.tum.cit.aet.hephaestus.reviews.checks.Admission.Decision;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Answer;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Claim;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Place;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Proof;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Standing;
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
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The Checks that answer criteria, with what each Review looked at and the Findings that explain the answers. The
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

    /**
     * The run that says it.
     *
     * @param orderedAt places its Review among the Reviews of the item
     * @param startedAt when the run got the corrections in force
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
            Instant startedAt) {}

    /**
     * Stores what a run answered, and ends the Checks that it replaces.
     *
     * @return whether the run missed a correction although the work changed too, so that the item needs another Review
     */
    public boolean admit(By by, RunAnswers answers, Instant at) throws IllegalArgumentException {
        var decision = decide(by, answers);
        bind(by, """
                INSERT INTO reviews.review_coverage(workspace_id,review_id,criterion_id,item_id,criterion_version_id,
                    workflow_version_id,item_version,complete,not_selected)
                SELECT :workspace,:review,"criterionId",:item,"criterionVersionId",:workflowVersion,:itemVersion,complete,
                    coalesce(cast(cast(:notSelected AS jsonb)->>cast("criterionId" AS text) AS int),0)
                FROM jsonb_to_recordset(cast(:rows AS jsonb)) AS r("criterionId" bigint,"criterionVersionId" bigint,
                    complete boolean)
                """, answers.coverage())
                .param("notSelected", json.writeValueAsString(decision.notSelected()))
                .update();
        end(by.workspace(), decision.ended(), at);
        for (var move : decision.moved()) {
            copy(by.workspace(), move.from(), move.to(), move.place(), null, at);
            copyOutputs(by.workspace(), move.from(), move.to());
            copyPeople(by.workspace(), move.from(), move.to());
            copyClaims(by.workspace(), move.from(), move.to());
            copyEvidence(by.workspace(), move.from(), move.to(), null);
        }
        checks(by, answers, decision, at);
        evidence(by.workspace(), claims(by, answers, decision, at));
        write(by, """
                INSERT INTO reviews.review_not_checked(workspace_id,review_id,criterion_id,item_id,part_type,part_key,
                    requirement_item_id,requirement_key,reason,corrected_check_id)
                SELECT :workspace,:review,"criterionId",:item,place->>'partType',place->>'partKey',
                    cast(requirement->>'item' AS bigint),requirement->>'key',reason,"correctedCheckId"
                FROM jsonb_to_recordset(cast(:rows AS jsonb)) AS r("criterionId" bigint,place jsonb,requirement jsonb,
                    reason text,"correctedCheckId" uuid)
                """, decision.unchecked());
        return decision.askAgain();
    }

    private void write(By by, String insert, List<?> rows) {
        if (!rows.isEmpty()) bind(by, insert, rows).update();
    }

    private JdbcClient.StatementSpec bind(By by, String sql, List<?> rows) {
        // A statement ignores a parameter that it does not name.
        return jdbc.sql(sql)
                .param("workspace", by.workspace())
                .param("review", by.review())
                .param("run", by.run())
                .param("item", by.item())
                .param("itemVersion", by.version())
                .param("workflow", by.workflow())
                .param("workflowVersion", by.workflowVersion())
                .param("rows", json.writeValueAsString(rows));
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
                        by.startedAt(),
                        standing,
                        (criterion, place) -> later.contains(At.of(criterion, place)))
                .decide();
    }

    private List<Standing> standing(By by) {
        return bind(by, """
                SELECT c.id,c.criterion_id,c.part_type,c.part_key,c.requirement_item_id,c.requirement_key,c.subject_digest,
                    c.status,c.option_key,c.value,c.total,c.recorded_at,r.ordered_at,
                    EXISTS (SELECT FROM reviews.evaluator_output o WHERE o.workspace_id=c.workspace_id
                      AND o.check_id=c.id AND o.evaluator='PERSON') AS corrected,
                    coalesce((SELECT jsonb_agg(jsonb_build_object('item',e.item_id,'partType',e.part_type,
                        'partKey',e.part_key,'digest',e.source_digest)) FROM reviews.evidence e
                      WHERE e.workspace_id=c.workspace_id AND e.kind='LOCATION' AND e.check_id=c.id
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
                            row.getTimestamp("recorded_at").toInstant(),
                            row.getTimestamp("ordered_at").toInstant(),
                            row.getBoolean("corrected"),
                            evidence.valueStream().map(CriterionChecks::spot).collect(Collectors.toSet()),
                            digests(evidence));
                })
                .list();
    }

    private static Map<Spot, String> digests(JsonNode evidence) {
        var digests = new HashMap<Spot, String>();
        for (var one : evidence)
            if (one.hasNonNull("digest"))
                digests.put(spot(one), one.required("digest").asString());
        return digests;
    }

    private static Spot spot(JsonNode place) {
        return new Spot(
                place.required("item").asLong(),
                place.required("partType").asString(),
                place.path("partKey").asString(null));
    }

    private static Place place(ResultSet row) throws SQLException {
        return new Place(row.getString("part_type"), row.getString("part_key"));
    }

    /** The places about which a Review that was ordered later already decided: it answered, or it saw them gone. */
    private Set<At> later(By by, List<At> places) {
        return new HashSet<>(bind(by, """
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
        bind(by, """
                INSERT INTO reviews.review_check(id,workspace_id,review_id,criterion_id,criterion_version_id,item_id,
                    item_version,answer_form,part_type,part_key,subject_digest,requirement_item_id,requirement_item_version,
                    requirement_key,requirement_quote,status,inconclusive_reason,option_key,value,total,explanation,
                    occurred_at,recorded_at,ended_at,end_reason,replaces_id)
                SELECT a.id,:workspace,:review,a."criterionId",a."criterionVersionId",:item,:itemVersion,a."answerForm",
                    a.place->>'partType',a.place->>'partKey',r.digest,cast(a.requirement->>'item' AS bigint),
                    a.requirement->>'version',a.requirement->>'key',a.requirement->>'quote',a.status,
                    a."inconclusiveReason",a."optionKey",a.value,a.total,a.explanation,a."occurredAt",
                    cast(:at AS timestamptz),CASE WHEN r.history THEN cast(:at AS timestamptz) END,
                    CASE WHEN r.history THEN 'REPLACED' END,r.replaces
                """ + ANSWERS, rows).param("at", Timestamp.from(at)).update();
        // A person whom a correction took away stays away from every later answer that follows it.
        write(by, """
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
        write(by, """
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
                LEFT JOIN LATERAL (SELECT u.id,u.model FROM public.llm_usage_event u WHERE u.workspace_id=:workspace
                    AND u.source_id=:run AND u.runtime_call=e.call ORDER BY u.source_attempt DESC LIMIT 1) call ON true
                """, rows);
    }

    // The Findings.

    /**
     * What the item has from earlier runs.
     *
     * @param about the place of its last active version, or null when that is the whole item
     * @param later whether a Review that was ordered after this one wrote it last
     */
    private record Known(
            UUID id, String kind, String state, @Nullable About about, boolean later, Map<Spot, String> digests) {
        Known {
            digests = Map.copyOf(digests);
        }

        /** A Finding that a person withdrew comes back only with other words of its evidence, or with a new place. */
        boolean returns(Claim claim, RunAnswers run) {
            return !state.equals("WITHDRAWN")
                    || changed(run)
                    || claim.evidence().stream()
                            .map(Proof::cited)
                            .anyMatch(one -> one != null && !digests.containsKey(one));
        }

        private boolean changed(RunAnswers run) {
            return digests.entrySet().stream()
                    .anyMatch(one ->
                            Standing.differs(one.getValue(), run.digests().get(one.getKey())));
        }

        /** Whether the run says again what a person withdrew, without naming it. */
        boolean repeats(Claim claim, RunAnswers run) {
            return state.equals("WITHDRAWN")
                    && kind.equals(claim.kind())
                    && Objects.equals(about, About.of(claim.about()))
                    && !changed(run);
        }
    }

    private record About(
            @Nullable String partType,
            @Nullable String partKey,
            @Nullable String quote) {
        static @Nullable About of(@Nullable Proof place) {
            return place == null ? null : new About(place.partType(), place.partKey(), place.quote());
        }
    }

    private record Version(UUID id, UUID findingId, Claim claim) {}

    private record Link(UUID checkId, UUID findingVersionId) {}

    private record Evidence(
            @Nullable UUID checkId,
            @Nullable UUID findingVersionId,
            @Nullable UUID disputeId,
            int ordinal,
            UUID id,
            Proof proof) {}

    private List<Evidence> claims(By by, RunAnswers answers, Decision decision, Instant at) {
        var evidence = new ArrayList<Evidence>();
        var known = known(by);
        var practices = practices(by.workspace(), answers.claims());
        boolean late = overtaken(by);
        var versions = new ArrayList<Version>();
        var links = new ArrayList<Link>();
        var used = new HashSet<UUID>();
        for (var claim : answers.claims())
            if (claim.known() != null && !used.add(claim.known())) throw new IllegalArgumentException("invalid");
        for (var claim : answers.claims()) {
            var explains = explained(claim, decision.admitted());
            boolean alone =
                    answers.answers().stream().noneMatch(one -> one.claims().contains(claim.number()));
            // An answer that did not come into force takes its explanation along. A later Review judged the item again.
            if (explains.isEmpty() && (!alone || late)) continue;
            if (claim.state().equals("ACTIVE")
                    && claim.explanation() == null
                    && claim.basis().stream().noneMatch(practices::contains)) continue;
            var before = named(claim, known);
            if (before == null
                    ? claim.state().equals("RESOLVED")
                            || (claim.known() != null && alone)
                            || known.stream().anyMatch(one -> one.repeats(claim, answers))
                    : !before.returns(claim, answers)) continue;
            var version = new Version(UUID.randomUUID(), before == null ? UUID.randomUUID() : before.id(), claim);
            versions.add(version);
            for (var answer : explains) links.add(new Link(answer.id(), version.id()));
            add(evidence, null, version.id(), claim.evidence());
        }
        for (var one : decision.admitted())
            add(evidence, one.answer().id(), null, one.answer().evidence());
        write(by, """
                INSERT INTO reviews.finding(id,workspace_id,item_id,kind)
                SELECT "findingId",:workspace,:item,claim->>'kind'
                FROM jsonb_to_recordset(cast(:rows AS jsonb)) AS r("findingId" uuid,claim jsonb)
                ON CONFLICT (id) DO NOTHING
                """, versions);
        if (!versions.isEmpty())
            bind(by, """
                INSERT INTO reviews.finding_version(id,workspace_id,finding_id,kind,number,review_id,run_id,item_version,
                    state,statement,severity,explanation,recorded_at)
                SELECT r.id,:workspace,r."findingId",c.kind,1+coalesce((SELECT max(v.number) FROM reviews.finding_version v
                        WHERE v.workspace_id=:workspace AND v.finding_id=r."findingId"),0),:review,:run,:itemVersion,
                    c.state,c.statement,c.severity,c.explanation,cast(:at AS timestamptz)
                FROM jsonb_to_recordset(cast(:rows AS jsonb)) AS r(id uuid,"findingId" uuid,claim jsonb)
                CROSS JOIN LATERAL jsonb_to_record(r.claim) AS c(kind text,state text,statement text,
                    severity text,explanation text)
                """, versions).param("at", Timestamp.from(at)).update();
        write(by, """
                INSERT INTO reviews.finding_basis(workspace_id,finding_version_id,ordinal,learning_entry_version_id)
                SELECT :workspace,r.id,b.ordinal-1,p.current_version_id
                FROM jsonb_to_recordset(cast(:rows AS jsonb)) AS r(id uuid,claim jsonb)
                CROSS JOIN LATERAL jsonb_array_elements_text(r.claim->'basis') WITH ORDINALITY AS b(slug,ordinal)
                JOIN practice p ON p.workspace_id=:workspace AND p.slug=b.slug AND p.state <> 'DRAFT'
                """, versions);
        write(by, """
                INSERT INTO reviews.finding_learning(workspace_id,finding_version_id,learning_entry_id)
                SELECT DISTINCT :workspace,r.id,p.id FROM jsonb_to_recordset(cast(:rows AS jsonb)) AS r(id uuid,claim jsonb)
                CROSS JOIN LATERAL jsonb_array_elements_text(r.claim->'learning') AS named(slug)
                JOIN practice p ON p.workspace_id=:workspace AND p.slug=named.slug AND p.state <> 'DRAFT'
                """, versions);
        write(by, """
                INSERT INTO reviews.check_finding(workspace_id,check_id,finding_version_id)
                SELECT :workspace,"checkId","findingVersionId"
                FROM jsonb_to_recordset(cast(:rows AS jsonb)) AS r("checkId" uuid,"findingVersionId" uuid)
                """, links);
        return evidence;
    }

    private static List<Answer> explained(Claim claim, List<Admitted> admitted) {
        return admitted.stream()
                .filter(one -> !one.history())
                .map(Admitted::answer)
                .filter(one -> one.claims().contains(claim.number()))
                .toList();
    }

    /** The Finding that the run names, or null when a later Review already wrote about it. */
    private static @Nullable Known named(Claim claim, List<Known> known) {
        if (claim.known() == null) return null;
        var named = known.stream()
                .filter(one -> one.id().equals(claim.known()) && one.kind().equals(claim.kind()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("invalid"));
        return named.later() ? null : named;
    }

    /** Those of the named practices that the workspace has in use or stopped. Nobody but an admin knows a draft. */
    private Set<String> practices(long workspace, List<Claim> claims) {
        var slugs = claims.stream().flatMap(one -> one.basis().stream()).collect(Collectors.toSet());
        if (slugs.isEmpty()) return slugs;
        return Set.copyOf(jdbc.sql("""
                        SELECT slug FROM practice WHERE workspace_id=:workspace AND slug IN (:slugs)
                          AND state <> 'DRAFT'
                        """)
                .param("workspace", workspace)
                .param("slugs", slugs)
                .query((row, _) -> row.getString("slug"))
                .list());
    }

    /** Whether a later Review of the same Workflow already judged the item. */
    private boolean overtaken(By by) {
        return bind(by, """
                SELECT EXISTS (SELECT FROM reviews.review_coverage s
                  JOIN reviews.criterion k ON k.id=s.criterion_id AND k.workspace_id=s.workspace_id
                    AND k.workflow_key=:workflow
                  JOIN public.review r ON r.id=s.review_id AND r.workspace_id=s.workspace_id
                    AND r.ordered_at>cast(:orderedAt AS timestamptz)
                  WHERE s.workspace_id=:workspace AND s.item_id=:item)
                """, List.of())
                .param("orderedAt", Timestamp.from(by.orderedAt()))
                .query(Boolean.class)
                .single();
    }

    private static void add(List<Evidence> all, @Nullable UUID check, @Nullable UUID finding, List<Proof> proofs) {
        int ordinal = 0;
        for (var proof : proofs) all.add(new Evidence(check, finding, null, ordinal++, UUID.randomUUID(), proof));
    }

    private void evidence(long workspace, List<Evidence> evidence) {
        if (evidence.isEmpty()) return;
        var rows = json.writeValueAsString(evidence);
        jdbc.sql("""
                INSERT INTO reviews.evidence(id,workspace_id,check_id,finding_version_id,dispute_id,ordinal,kind,is_subject,
                    item_id,version,connection_id,part_type,part_key,side,start_line,end_line,quote,quote_before,quote_after,
                    source_digest,search_text,search_relation,searched_count)
                SELECT r.id,:workspace,r."checkId",r."findingVersionId",r."disputeId",r.ordinal,p.kind,p.subject,
                    p."itemId",p.version,public.acting_connection(:workspace, p."itemId"),p."partType",p."partKey",p.side,p."startLine",p."endLine",
                    p.quote,p."quoteBefore",p."quoteAfter",p."sourceDigest",p."searchText",p."searchRelation",
                    p."searchedCount"
                FROM jsonb_to_recordset(cast(:rows AS jsonb)) AS r(id uuid,"checkId" uuid,"findingVersionId" uuid,
                    "disputeId" uuid,ordinal int,proof jsonb)
                CROSS JOIN LATERAL jsonb_to_record(r.proof) AS p(kind text,subject boolean,"itemId" bigint,version text,
                    "partType" text,"partKey" text,side text,"startLine" int,"endLine" int,quote text,"quoteBefore" text,
                    "quoteAfter" text,"sourceDigest" text,"searchText" text,"searchRelation" text,"searchedCount" int)
                """).param("workspace", workspace).param("rows", rows).update();
        jdbc.sql("""
                INSERT INTO reviews.evidence_person(workspace_id,evidence_id,provider_user_id)
                SELECT DISTINCT :workspace,r.id,cast(writer AS bigint)
                FROM jsonb_to_recordset(cast(:rows AS jsonb)) AS r(id uuid,proof jsonb)
                CROSS JOIN LATERAL jsonb_array_elements_text(r.proof->'people') AS writer
                """).param("workspace", workspace).param("rows", rows).update();
    }

    private static final String NEWEST = """
        JOIN LATERAL (SELECT * FROM reviews.finding_version n
            WHERE n.workspace_id=f.workspace_id AND n.finding_id=f.id ORDER BY n.number DESC LIMIT 1) v ON true
        """;
    /** The evidence of the last active version of {@code f}. A version that a person withdrew has none. */
    private static final String LAST_SAID = """
        LEFT JOIN LATERAL (SELECT (array_agg(e.finding_version_id))[1] AS version,
              jsonb_agg(jsonb_build_object('partType',e.part_type,'partKey',e.part_key,'quote',e.quote))
                FILTER (WHERE e.is_subject)->0 AS about,
              jsonb_agg(jsonb_build_object('item',e.item_id,'partType',e.part_type,'partKey',e.part_key,
                'digest',e.source_digest)) FILTER (WHERE num_nulls(e.item_id,e.part_type,e.source_digest)=0) AS evidence
            FROM reviews.evidence e WHERE e.workspace_id=f.workspace_id AND e.finding_version_id=(
              SELECT a.id FROM reviews.finding_version a WHERE a.workspace_id=f.workspace_id AND a.finding_id=f.id
                AND a.state='ACTIVE' ORDER BY a.number DESC LIMIT 1)) said ON true
        """;
    /** The questions of this Workflow that the Finding {@code f} explained, by their key at that time. */
    private static final String EXPLAINED = """
        LEFT JOIN LATERAL (SELECT array_agg(DISTINCT w.key) AS keys FROM reviews.finding_version a
            JOIN reviews.check_finding l ON l.finding_version_id=a.id AND l.workspace_id=a.workspace_id
            JOIN reviews.review_check c ON c.id=l.check_id AND c.workspace_id=l.workspace_id
            JOIN reviews.review_coverage s ON s.review_id=c.review_id AND s.criterion_id=c.criterion_id
              AND s.item_id=c.item_id AND s.workspace_id=c.workspace_id
            JOIN reviews.workflow_version_criterion w ON w.workflow_version_id=s.workflow_version_id
              AND w.criterion_id=c.criterion_id AND w.workspace_id=c.workspace_id AND w.workflow_key=:workflow
            WHERE a.workspace_id=f.workspace_id AND a.finding_id=f.id) asked ON true
        """;
    /** Only the run can tell the Workflow of a Finding that explains no answer. */
    private static final String OF_WORKFLOW = """
        WHERE f.workspace_id=:workspace AND f.item_id=:item AND (asked.keys IS NOT NULL
          OR EXISTS (SELECT FROM reviews.finding_version a JOIN public.review_assignment run ON run.run_id=a.run_id
              AND run.workspace_id=a.workspace_id
            WHERE a.workspace_id=f.workspace_id AND a.finding_id=f.id AND run.workflow_version->>'workflow'=:workflow))
        """;

    private List<Known> known(By by) {
        return bind(by, """
                SELECT f.id,f.kind,v.state,said.about,coalesce(said.evidence,'[]') AS evidence,
                    EXISTS (SELECT FROM public.review r WHERE r.id=v.review_id AND r.workspace_id=f.workspace_id
                      AND r.ordered_at>cast(:orderedAt AS timestamptz)) AS later
                FROM reviews.finding f
                """ + NEWEST + LAST_SAID + EXPLAINED + OF_WORKFLOW + " ORDER BY f.id", List.of())
                .param("orderedAt", Timestamp.from(by.orderedAt()))
                .query((row, _) -> {
                    var about = row.getString("about");
                    return new Known(
                            row.getObject("id", UUID.class),
                            row.getString("kind"),
                            row.getString("state"),
                            about == null ? null : json.readValue(about, About.class),
                            row.getBoolean("later"),
                            digests(json.readTree(row.getString("evidence"))));
                })
                .list();
    }

    /**
     * Shows a Finding as the same one as another of the item. Reads follow it only while the other is active, so a
     * withdrawn Finding hides nothing. A chain is refused.
     */
    public void duplicate(long workspace, UUID finding, UUID of) throws IllegalArgumentException {
        int marked = jdbc.sql("""
                UPDATE reviews.finding f SET duplicate_of_id=:of
                WHERE f.workspace_id=:workspace AND f.id=:finding AND f.id<>:of
                  AND NOT EXISTS (SELECT FROM reviews.finding other WHERE other.workspace_id=:workspace
                    AND (other.duplicate_of_id=:finding OR (other.id=:of AND other.duplicate_of_id IS NOT NULL)))
                """)
                .param("workspace", workspace)
                .param("finding", finding)
                .param("of", of)
                .update();
        if (marked == 0) throw new IllegalArgumentException("invalid");
    }

    // What a person says against it.

    /** @param evidence what the person points at. It goes over to the answer that follows a correction. */
    public record Dispute(
            UUID id,
            @Nullable UUID check,
            @Nullable UUID findingVersion,
            String about,
            String reason,
            long account,
            List<Proof> evidence) {
        public Dispute {
            evidence = List.copyOf(evidence);
        }
    }

    public void dispute(long workspace, Dispute dispute, Instant at) {
        jdbc.sql("""
                INSERT INTO reviews.dispute(id,workspace_id,check_id,finding_version_id,about,reason,created_by_id,created_at)
                VALUES (:id,:workspace,cast(:check AS uuid),cast(:finding AS uuid),:about,:reason,:account,
                    cast(:at AS timestamptz))
                """)
                .param("id", dispute.id())
                .param("workspace", workspace)
                .param("check", dispute.check(), Types.OTHER)
                .param("finding", dispute.findingVersion(), Types.OTHER)
                .param("about", dispute.about())
                .param("reason", dispute.reason())
                .param("account", dispute.account())
                .param("at", Timestamp.from(at))
                .update();
        var evidence = new ArrayList<Evidence>();
        int ordinal = 0;
        for (var proof : dispute.evidence())
            evidence.add(new Evidence(null, null, dispute.id(), ordinal++, UUID.randomUUID(), proof));
        if (!evidence.isEmpty()) evidence(workspace, evidence);
    }

    /**
     * @param correction what is right instead, exactly for a CORRECTED decision
     * @param withdrawn the version of each Finding that explained the corrected answer and that goes with it. The others
     *     stay: a Finding is a conclusion of its own
     */
    public record Ruling(
            UUID dispute,
            String decision,
            String reason,
            long account,
            @Nullable Correction correction,
            List<UUID> withdrawn) {
        public Ruling {
            withdrawn = List.copyOf(withdrawn);
        }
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

    private record Disputed(@Nullable UUID check, @Nullable UUID findingVersion) {}

    /** Whether there was an open dispute of this person to take back. A decision at the same time wins or finds none. */
    public boolean withdraw(long workspace, UUID dispute, long account) {
        return jdbc.sql("""
                        DELETE FROM reviews.dispute
                        WHERE workspace_id=:workspace AND id=:id AND created_by_id=:account AND decision IS NULL
                        """)
                        .param("workspace", workspace)
                        .param("id", dispute)
                        .param("account", account)
                        .update()
                == 1;
    }

    /** Records the decision once, and carries it out. An answer that changed since the dispute is not corrected. */
    public void decide(long workspace, Ruling ruling, Instant at)
            throws IllegalArgumentException, IllegalStateException {
        boolean corrected = ruling.decision().equals("CORRECTED");
        if (corrected != (ruling.correction() != null)) throw new IllegalArgumentException("invalid");
        var disputed = jdbc.sql("""
                UPDATE reviews.dispute SET decision=:decision,decision_reason=:reason,decided_by_id=:account,
                    decided_at=cast(:at AS timestamptz)
                WHERE workspace_id=:workspace AND id=:id AND decision IS NULL RETURNING check_id,finding_version_id
                """)
                .param("workspace", workspace)
                .param("id", ruling.dispute())
                .param("decision", ruling.decision())
                .param("reason", ruling.reason())
                .param("account", ruling.account())
                .param("at", Timestamp.from(at))
                .query((row, _) -> new Disputed(row.getObject(1, UUID.class), row.getObject(2, UUID.class)))
                .optional()
                .orElseThrow(() -> new IllegalStateException("This dispute is already decided or was taken back."));
        if (disputed.findingVersion() != null) {
            if (!ruling.withdrawn().isEmpty()) throw new IllegalArgumentException("invalid");
            if (ruling.decision().equals("WITHDRAWN"))
                restate(workspace, disputed.findingVersion(), "WITHDRAWN", null, at);
            else if (ruling.correction() instanceof Correction.Stated(var statement))
                restate(workspace, disputed.findingVersion(), "ACTIVE", statement, at);
            else if (corrected) throw new IllegalArgumentException("invalid");
            return;
        }
        if (ruling.correction() == null) {
            if (!ruling.withdrawn().isEmpty()) throw new IllegalArgumentException("invalid");
            return;
        }
        var from = inForce(workspace, Objects.requireNonNull(disputed.check()))
                .orElseThrow(
                        () -> new IllegalStateException("This answer has changed since. Look at the new one first."));
        for (var version : ruling.withdrawn()) {
            if (!explains(workspace, version, from)) throw new IllegalArgumentException("invalid");
            restate(workspace, version, "WITHDRAWN", null, at);
        }
        var to = UUID.randomUUID();
        end(workspace, List.of(new Admission.End(from, "CORRECTED")), at);
        switch (ruling.correction()) {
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
                        .param("account", ruling.account())
                        .update();
                copyPeople(workspace, from, to);
                copyEvidence(workspace, from, to, ruling.dispute());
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
                copyEvidence(workspace, from, to, ruling.dispute());
            }
            case Correction.Stated _ -> throw new IllegalArgumentException("invalid");
        }
    }

    private boolean explains(long workspace, UUID version, UUID check) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT FROM reviews.check_finding
                  WHERE workspace_id=? AND finding_version_id=? AND check_id=?)
                """)
                .params(workspace, version, check)
                .query(Boolean.class)
                .single();
    }

    /** The Check in force that gives the same answer as this one, which it continues. */
    private Optional<UUID> inForce(long workspace, UUID check) {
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

    /** Writes what a person decided as the newest version of the Finding, with its evidence and its answers. */
    private void restate(long workspace, UUID version, String state, @Nullable String statement, Instant at) {
        var id = UUID.randomUUID();
        var from = jdbc.sql("""
                INSERT INTO reviews.finding_version(id,workspace_id,finding_id,kind,number,item_version,state,statement,severity,
                    explanation,recorded_at)
                SELECT :id,v.workspace_id,v.finding_id,v.kind,v.number+1,v.item_version,:state,
                    coalesce(:statement,v.statement),v.severity,v.explanation,cast(:at AS timestamptz)
                FROM reviews.finding_version said JOIN reviews.finding f ON f.id=said.finding_id
                  AND f.workspace_id=said.workspace_id
                """ + NEWEST + """
                WHERE said.workspace_id=:workspace AND said.id=:version AND v.state='ACTIVE'
                RETURNING (SELECT p.id FROM reviews.finding_version p WHERE p.workspace_id=:workspace
                  AND p.finding_id=finding_version.finding_id AND p.number=finding_version.number-1)
                """)
                .param("workspace", workspace)
                .param("id", id)
                .param("version", version)
                .param("state", state)
                .param("statement", statement, Types.VARCHAR)
                .param("at", Timestamp.from(at))
                .query(UUID.class)
                .optional()
                .orElseThrow(() -> new IllegalStateException("This Finding has changed since. Look at it first."));
        if (!state.equals("ACTIVE")) return;
        for (var columns : List.of(
                "check_finding(finding_version_id,workspace_id,check_id)",
                "finding_learning(finding_version_id,workspace_id,learning_entry_id)",
                "finding_basis(finding_version_id,workspace_id,ordinal,learning_entry_version_id,item_id,version,"
                        + "connection_id,part_type,part_key,start_line,end_line,node_key,quote,quote_before,quote_after,"
                        + "source_digest)"))
            copy(
                    workspace,
                    from,
                    id,
                    "INSERT INTO reviews." + columns + " SELECT :to"
                            + columns.substring(columns.indexOf(','), columns.length() - 1)
                            + " FROM reviews." + columns.substring(0, columns.indexOf('('))
                            + " WHERE workspace_id=:workspace AND finding_version_id=:from");
        copyEvidence(workspace, "finding_version_id", id, "e.finding_version_id=:from", from, null);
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
                    requirement_key,requirement_quote,status,inconclusive_reason,option_key,value,total,explanation,
                    occurred_at,recorded_at,replaces_id)
                SELECT :to,c.workspace_id,c.review_id,c.criterion_id,c.criterion_version_id,c.item_id,c.item_version,
                    c.answer_form,CASE WHEN m.place IS NULL THEN c.part_type ELSE m.place->>'partType' END,
                    CASE WHEN m.place IS NULL THEN c.part_key ELSE m.place->>'partKey' END,c.subject_digest,
                    c.requirement_item_id,c.requirement_item_version,c.requirement_key,c.requirement_quote,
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

    private void copyEvidence(long workspace, UUID from, UUID to, @Nullable UUID dispute) {
        copyEvidence(
                workspace, "check_id", to, "(e.check_id=:from OR e.dispute_id=cast(:dispute AS uuid))", from, dispute);
    }

    private void copyEvidence(long workspace, String owner, UUID to, String which, UUID from, @Nullable UUID dispute) {
        jdbc.sql("""
                WITH source AS MATERIALIZED (
                  SELECT gen_random_uuid() AS copy,
                    row_number() OVER (ORDER BY e.check_id,e.finding_version_id,e.dispute_id,e.ordinal)-1 AS place,e.*
                  FROM reviews.evidence e WHERE e.workspace_id=:workspace AND %s),
                copied AS (
                  INSERT INTO reviews.evidence(id,workspace_id,%s,ordinal,kind,is_subject,note,item_id,version,
                      connection_id,part_type,part_key,side,start_line,end_line,node_key,quote,quote_before,quote_after,
                      source_digest,search_text,search_relation,searched_count)
                  SELECT copy,workspace_id,:to,place,kind,is_subject,note,item_id,version,connection_id,part_type,
                      part_key,side,start_line,end_line,node_key,quote,quote_before,quote_after,source_digest,search_text,
                      search_relation,searched_count FROM source)
                INSERT INTO reviews.evidence_person(workspace_id,evidence_id,provider_user_id,account_id)
                SELECT p.workspace_id,source.copy,p.provider_user_id,p.account_id FROM source
                JOIN reviews.evidence_person p ON p.evidence_id=source.id AND p.workspace_id=source.workspace_id
                """.formatted(which, owner))
                .param("workspace", workspace)
                .param("to", to)
                .param("from", from)
                .param("dispute", dispute, Types.OTHER)
                .update();
    }

    // What later runs and pages need.

    public boolean any(long workspace, UUID review) {
        return jdbc.sql("SELECT EXISTS (SELECT FROM reviews.review_check WHERE workspace_id=? AND review_id=?)")
                .params(workspace, review)
                .query(Boolean.class)
                .single();
    }

    /**
     * What an earlier Review left, in the words of the runtime contract.
     *
     * @param people everyone whose words it can hold, for the erasure of what the run gets
     * @param account the person who decided it, or null
     */
    public record Earlier(
            JsonNode told,
            List<PersonIdentity> people,
            @Nullable Long account) {
        public Earlier {
            people = List.copyOf(people);
        }
    }

    private static final String WRITERS = """
        (SELECT jsonb_agg(DISTINCT jsonb_build_array(u.server_id,u.provider_user_key,u.provider_team_id))
          FROM reviews.evidence e JOIN reviews.evidence_person p ON p.evidence_id=e.id AND p.workspace_id=e.workspace_id
          JOIN public.provider_user u ON u.id=p.provider_user_id WHERE e.workspace_id=%s) AS writers
        """;

    /** The Findings of the item that this Workflow left active, and those that a person withdrew. */
    public List<Earlier> findings(long workspace, long item, String workflow) {
        return earlier(
                workspace,
                item,
                workflow,
                """
                SELECT jsonb_strip_nulls(jsonb_build_object('id',f.id,'kind',f.kind,'statement',v.statement,
                    'withdrawn',CASE v.state WHEN 'WITHDRAWN' THEN true END,'partType',said.about->'partType',
                    'partKey',said.about->'partKey','criteria',coalesce(to_jsonb(asked.keys),'[]'))) AS told,NULL::bigint AS account,
                """ + WRITERS.formatted("f.workspace_id AND e.finding_version_id=said.version") + """
                FROM reviews.finding f
                """ + NEWEST
                        + LAST_SAID + EXPLAINED
                        + OF_WORKFLOW + """
                  AND v.state<>'RESOLVED' AND NOT EXISTS (SELECT FROM reviews.finding kept
                    JOIN LATERAL (SELECT state FROM reviews.finding_version n WHERE n.workspace_id=kept.workspace_id
                      AND n.finding_id=kept.id ORDER BY n.number DESC LIMIT 1) now ON now.state='ACTIVE'
                    WHERE kept.workspace_id=f.workspace_id AND kept.id=f.duplicate_of_id)
                ORDER BY f.id
                """);
    }

    /** The answers of people that are in force about the item, with the reason of the last decision. */
    public List<Earlier> corrections(long workspace, long item, String workflow) {
        return earlier(workspace, item, workflow, """
                SELECT jsonb_strip_nulls(jsonb_build_object('id',c.id,'criterion',w.key,'partType',c.part_type,
                    'partKey',c.part_key,'requirement',c.requirement_quote,
                    'answer',CASE c.status WHEN 'NOT_APPLICABLE' THEN 'Does not apply'
                      WHEN 'INCONCLUSIVE' THEN 'Could not determine' ELSE coalesce(t.label,trim_scale(c.value)::text
                        ||coalesce(' of '||trim_scale(c.total)::text,'')) END,
                    'reason',ruled.decision_reason,'evidence',coalesce((SELECT jsonb_agg(DISTINCT jsonb_strip_nulls(
                        jsonb_build_object('item',e.item_id::text,'partType',e.part_type,'partKey',e.part_key)))
                      FROM reviews.evidence e WHERE e.workspace_id=c.workspace_id AND e.check_id=c.id
                        AND num_nulls(e.item_id,e.part_type)=0),'[]'))) AS told,ruled.decided_by_id AS account,
                """ + WRITERS.formatted("c.workspace_id AND e.check_id=c.id") + """
                FROM reviews.review_check c
                JOIN reviews.review_coverage s ON s.review_id=c.review_id AND s.criterion_id=c.criterion_id
                  AND s.item_id=c.item_id AND s.workspace_id=c.workspace_id
                JOIN reviews.workflow_version_criterion w ON w.workflow_version_id=s.workflow_version_id
                  AND w.criterion_id=c.criterion_id AND w.workspace_id=c.workspace_id AND w.workflow_key=:workflow
                LEFT JOIN reviews.answer_option t ON t.criterion_version_id=c.criterion_version_id
                  AND t.key=c.option_key AND t.workspace_id=c.workspace_id
                JOIN LATERAL (WITH RECURSIVE before AS (SELECT c.id,c.replaces_id UNION ALL
                      SELECT b.id,b.replaces_id FROM before JOIN reviews.review_check b ON b.id=before.replaces_id
                        AND b.workspace_id=c.workspace_id)
                    SELECT d.decision_reason,d.decided_by_id FROM before JOIN reviews.dispute d ON d.check_id=before.id
                      AND d.workspace_id=c.workspace_id AND d.decision='CORRECTED'
                    ORDER BY d.decided_at DESC LIMIT 1) ruled ON true
                WHERE c.workspace_id=:workspace AND c.item_id=:item AND c.ended_at IS NULL
                  AND EXISTS (SELECT FROM reviews.evaluator_output o WHERE o.workspace_id=c.workspace_id
                    AND o.check_id=c.id AND o.evaluator='PERSON')
                ORDER BY c.recorded_at,c.id
                """);
    }

    private List<Earlier> earlier(long workspace, long item, String workflow, String sql) {
        return jdbc.sql(sql)
                .param("workspace", workspace)
                .param("item", item)
                .param("workflow", workflow)
                .query((row, _) -> {
                    var writers = row.getString("writers");
                    return new Earlier(
                            json.readTree(row.getString("told")),
                            writers == null
                                    ? List.of()
                                    : json.readTree(writers)
                                            .valueStream()
                                            .map(one -> PersonIdentity.of(
                                                    one.required(0).asLong(),
                                                    one.required(1).asString(),
                                                    one.required(2).asString()))
                                            .toList(),
                            row.getObject("account", Long.class));
                })
                .list();
    }

    /**
     * Erases what the Reviews of these items found. A Check of other work that quotes one of them stays, without the
     * words: it is about that work. A Check that compares other work with a requirement of an erased item goes too.
     * The caller can hold work of several workspaces, so each call binds its own.
     *
     * @return how many rows it erased or emptied, without those that go with them
     */
    public int erase(long workspace, List<Long> items) {
        var erased = new AtomicInteger();
        owners.inWorkspaceJob(workspace, () -> erased.set(eraseRows(workspace, items)));
        return erased.get();
    }

    private int eraseRows(long workspace, List<Long> items) {
        int erased = 0;
        for (var sql : List.of(
                "DELETE FROM reviews.finding WHERE workspace_id=:workspace AND item_id IN (:items)",
                "DELETE FROM reviews.review_coverage WHERE workspace_id=:workspace AND item_id IN (:items)",
                "DELETE FROM reviews.review_check WHERE workspace_id=:workspace AND requirement_item_id IN (:items)",
                "DELETE FROM reviews.review_not_checked WHERE workspace_id=:workspace AND requirement_item_id IN (:items)",
                "UPDATE reviews.evidence SET quote=NULL,quote_before=NULL,quote_after=NULL,note=NULL"
                        + " WHERE workspace_id=:workspace AND item_id IN (:items)"
                        + " AND num_nonnulls(quote,note)>0"))
            erased += jdbc.sql(sql)
                    .param("workspace", workspace)
                    .param("items", items)
                    .update();
        return erased;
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
