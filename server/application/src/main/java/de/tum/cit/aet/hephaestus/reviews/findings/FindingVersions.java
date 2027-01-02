package de.tum.cit.aet.hephaestus.reviews.findings;

import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Spot;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionChecks.By;
import de.tum.cit.aet.hephaestus.reviews.checks.ResultStatements;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Answer;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Claim;
import de.tum.cit.aet.hephaestus.reviews.evidence.ReviewEvidence;
import de.tum.cit.aet.hephaestus.reviews.evidence.ReviewEvidence.Evidence;
import de.tum.cit.aet.hephaestus.reviews.evidence.ReviewEvidence.Proof;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A Finding keeps its identity across Reviews. A Check links to the version that explained its answer. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class FindingVersions {
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final ReviewEvidence sources;
    private final ResultStatements statements;

    /**
     * What the item has from earlier runs.
     *
     * @param about the place and the evidence of its last active version
     * @param later whether a Review that was ordered after this one wrote it last
     */
    private record Known(UUID id, String kind, String state, About about, boolean later, Map<Spot, String> digests) {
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
                            RunAnswers.differs(one.getValue(), run.digests().get(one.getKey())));
        }

        /** Whether the run says again what a person withdrew, without naming it. */
        boolean repeats(Claim claim, RunAnswers run) {
            return state.equals("WITHDRAWN")
                    && kind.equals(claim.kind())
                    && about.equals(About.of(claim))
                    && !about.equals(About.NOTHING)
                    && !changed(run);
        }
    }

    /**
     * What tells two Findings of one kind apart when the run names neither.
     *
     * @param partType absent for the whole item
     * @param rests the first words that it quotes or that it looked for
     */
    private record About(
            @Nullable String partType,
            @Nullable String partKey,
            @Nullable String rests) {
        static final About NOTHING = new About(null, null, null);

        static About of(Claim claim) {
            var place = claim.about();
            return new About(
                    place == null ? null : place.partType(),
                    place == null ? null : place.partKey(),
                    claim.evidence().stream()
                            .flatMap(one -> Stream.of(one.quote(), one.searchText()))
                            .filter(Objects::nonNull)
                            .findFirst()
                            .orElse(null));
        }
    }

    private record Version(UUID id, UUID findingId, Claim claim) {}

    private record Link(UUID checkId, UUID findingVersionId) {}

    public List<Evidence> record(By by, RunAnswers answers, List<Answer> admitted, Instant at)
            throws IllegalArgumentException {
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
            var explains = explained(claim, admitted);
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
            ReviewEvidence.add(evidence, null, version.id(), claim.evidence());
        }
        statements.write(by, """
                INSERT INTO reviews.finding(id,workspace_id,item_id,kind)
                SELECT "findingId",:workspace,:item,claim->>'kind'
                FROM jsonb_to_recordset(cast(:rows AS jsonb)) AS r("findingId" uuid,claim jsonb)
                ON CONFLICT (id) DO NOTHING
                """, versions);
        if (!versions.isEmpty())
            statements.bind(by, """
                INSERT INTO reviews.finding_version(id,workspace_id,finding_id,kind,number,review_id,run_id,item_version,
                    state,statement,severity,explanation,recorded_at)
                SELECT r.id,:workspace,r."findingId",c.kind,1+coalesce((SELECT max(v.number) FROM reviews.finding_version v
                        WHERE v.workspace_id=:workspace AND v.finding_id=r."findingId"),0),:review,:run,:itemVersion,
                    c.state,c.statement,c.severity,c.explanation,cast(:at AS timestamptz)
                FROM jsonb_to_recordset(cast(:rows AS jsonb)) AS r(id uuid,"findingId" uuid,claim jsonb)
                CROSS JOIN LATERAL jsonb_to_record(r.claim) AS c(kind text,state text,statement text,
                    severity text,explanation text)
                """, versions).param("at", Timestamp.from(at)).update();
        statements.write(by, """
                INSERT INTO reviews.finding_basis(workspace_id,finding_version_id,ordinal,learning_entry_id,
                    learning_entry_version_id)
                SELECT :workspace,r.id,b.ordinal-1,e.id,""" + NAMED_VERSION.formatted("criterion_basis") + """
                FROM jsonb_to_recordset(cast(:rows AS jsonb)) AS r(id uuid,claim jsonb)
                CROSS JOIN LATERAL jsonb_array_elements_text(r.claim->'basis') WITH ORDINALITY AS b(key,ordinal)
                JOIN public.learning_entry_view e ON e.workspace_id=:workspace AND e.key=b.key
                  AND e.type='PRACTICE' AND e.current_version_id IS NOT NULL
                """, versions);
        statements.write(by, """
                INSERT INTO reviews.finding_learning(workspace_id,finding_version_id,learning_entry_id,
                    learning_entry_version_id)
                SELECT DISTINCT :workspace,r.id,e.id,""" + NAMED_VERSION.formatted("criterion_learning") + """
                FROM jsonb_to_recordset(cast(:rows AS jsonb)) AS r(id uuid,claim jsonb)
                CROSS JOIN LATERAL jsonb_array_elements_text(r.claim->'learning') AS named(key)
                JOIN public.learning_entry_view e ON e.workspace_id=:workspace AND e.key=named.key
                  AND e.current_version_id IS NOT NULL
                """, versions);
        statements.write(by, """
                INSERT INTO reviews.check_finding(workspace_id,check_id,finding_version_id)
                SELECT :workspace,"checkId","findingVersionId"
                FROM jsonb_to_recordset(cast(:rows AS jsonb)) AS r("checkId" uuid,"findingVersionId" uuid)
                """, links);
        return evidence;
    }

    private static List<Answer> explained(Claim claim, List<Answer> admitted) {
        return admitted.stream()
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

    /** Those of the named practices that the workspace published. Nobody but an admin knows a draft. */
    private Set<String> practices(long workspace, List<Claim> claims) {
        var keys = claims.stream().flatMap(one -> one.basis().stream()).collect(Collectors.toSet());
        if (keys.isEmpty()) return keys;
        return Set.copyOf(jdbc.sql("""
                        SELECT key FROM public.learning_entry_view WHERE workspace_id=:workspace AND key IN (:keys)
                          AND type='PRACTICE' AND current_version_id IS NOT NULL
                        """)
                .param("workspace", workspace)
                .param("keys", keys)
                .query((row, _) -> row.getString("key"))
                .list());
    }

    /** Whether a later Review of the same Workflow already judged the item. */
    private boolean overtaken(By by) {
        return statements
                .bind(by, """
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

    /** The words of the entry {@code e} that the questions of this run named, so a Finding keeps what the run read. */
    private static final String NAMED_VERSION = """
        coalesce((SELECT v.id FROM reviews.workflow_version_criterion q
            JOIN reviews.%s s ON s.criterion_version_id=q.criterion_version_id AND s.workspace_id=q.workspace_id
            JOIN public.learning_entry_version_view v ON v.id=s.learning_entry_version_id AND v.workspace_id=s.workspace_id
            WHERE q.workspace_id=:workspace AND q.workflow_version_id=:workflowVersion
              AND v.learning_entry_id=e.id ORDER BY v.number DESC LIMIT 1),e.current_version_id)
        """;

    private static final String NEWEST = """
        JOIN LATERAL (SELECT * FROM reviews.finding_version n
            WHERE n.workspace_id=f.workspace_id AND n.finding_id=f.id ORDER BY n.number DESC LIMIT 1) v ON true
        """;
    /** The evidence of the last active version of {@code f}. A version that a person withdrew has none. */
    private static final String LAST_SAID = """
        LEFT JOIN LATERAL (SELECT (array_agg(e.finding_version_id))[1] AS version,
              jsonb_build_object('partType',min(e.part_type) FILTER (WHERE e.is_subject),
                'partKey',min(e.part_key) FILTER (WHERE e.is_subject),
                'rests',(array_agg(coalesce(e.quote,e.search_text) ORDER BY e.ordinal)
                  FILTER (WHERE num_nonnulls(e.quote,e.search_text)>0))[1]) AS about,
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
        return statements
                .bind(by, """
                SELECT f.id,f.kind,v.state,said.about,coalesce(said.evidence,'[]') AS evidence,
                    EXISTS (SELECT FROM public.review r WHERE r.id=v.review_id AND r.workspace_id=f.workspace_id
                      AND r.ordered_at>cast(:orderedAt AS timestamptz)) AS later
                FROM reviews.finding f
                """ + NEWEST + LAST_SAID + EXPLAINED + OF_WORKFLOW + " ORDER BY f.id", List.of())
                .param("orderedAt", Timestamp.from(by.orderedAt()))
                .query((row, _) -> new Known(
                        row.getObject("id", UUID.class),
                        row.getString("kind"),
                        row.getString("state"),
                        json.readValue(row.getString("about"), About.class),
                        row.getBoolean("later"),
                        ReviewEvidence.digests(json.readTree(row.getString("evidence")))))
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

    public boolean restate(long workspace, UUID version, String state, @Nullable String statement, Instant at) {
        var id = UUID.randomUUID();
        var previous = jdbc.sql("""
                INSERT INTO reviews.finding_version(id,workspace_id,finding_id,kind,number,item_version,state,statement,severity,
                    explanation,recorded_at)
                SELECT :id,v.workspace_id,v.finding_id,v.kind,v.number+1,v.item_version,:state,
                    coalesce(:statement,v.statement),v.severity,v.explanation,cast(:at AS timestamptz)
                FROM reviews.finding_version said JOIN reviews.finding f ON f.id=said.finding_id
                  AND f.workspace_id=said.workspace_id
                """ + NEWEST + """
                WHERE said.workspace_id=:workspace AND said.id=:version AND v.id=said.id AND v.state='ACTIVE'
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
                .optional();
        if (previous.isEmpty()) return false;
        if (!state.equals("ACTIVE")) return true;
        var from = previous.orElseThrow();
        for (var columns : List.of(
                "check_finding(finding_version_id,workspace_id,check_id)",
                "finding_learning(finding_version_id,workspace_id,learning_entry_id,learning_entry_version_id)",
                "finding_basis(finding_version_id,workspace_id,ordinal,learning_entry_id,learning_entry_version_id,item_id,"
                        + "version,connection_id,part_type,part_key,start_line,end_line,quote,quote_before,quote_after,"
                        + "source_digest)"))
            copy(
                    workspace,
                    from,
                    id,
                    "INSERT INTO reviews." + columns + " SELECT :to"
                            + columns.substring(columns.indexOf(','), columns.length() - 1)
                            + " FROM reviews." + columns.substring(0, columns.indexOf('('))
                            + " WHERE workspace_id=:workspace AND finding_version_id=:from");
        sources.copyFinding(workspace, from, id);
        return true;
    }

    private void copy(long workspace, UUID from, UUID to, String insert) {
        jdbc.sql(insert)
                .param("workspace", workspace)
                .param("from", from)
                .param("to", to)
                .update();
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
          JOIN public.provider_user_view u ON u.id=p.provider_user_id WHERE e.workspace_id=%s) AS writers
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
                    'partKey',c.part_key,'requirement',(SELECT q.quote FROM reviews.evidence q
                        WHERE q.workspace_id=c.workspace_id AND q.check_id=c.id AND q.is_requirement),
                    'answer',CASE c.status WHEN 'NOT_APPLICABLE' THEN 'Does not apply'
                      WHEN 'INCONCLUSIVE' THEN 'Could not determine' ELSE coalesce(t.label,trim_scale(c.value)::text
                        ||coalesce(' of '||trim_scale(c.total)::text,'')) END,
                    'reason',ruled.decision_reason,'evidence',coalesce((SELECT jsonb_agg(DISTINCT jsonb_strip_nulls(
                        jsonb_build_object('item',e.item_id::text,'partType',e.part_type,'partKey',e.part_key)))
                      FROM reviews.evidence e WHERE e.workspace_id=c.workspace_id AND e.check_id=c.id AND NOT e.is_requirement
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
}
