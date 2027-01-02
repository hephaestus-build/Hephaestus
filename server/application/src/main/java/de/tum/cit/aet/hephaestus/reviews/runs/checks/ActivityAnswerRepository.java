package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkCheckDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.AnswerPeople;
import de.tum.cit.aet.hephaestus.reviews.checks.BoardAudience;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
class ActivityAnswerRepository {
    private final JdbcClient jdbc;

    record Source(long item, @Nullable Long connection) {}

    record Answer(
            long workspace,
            long item,
            UUID review,
            @Nullable UUID run,
            Instant recordedAt,
            boolean staff,
            Set<Long> people,
            Set<Source> proof,
            boolean supported,
            WorkCheckDTO check) {
        Set<Long> sources() {
            var items = new HashSet<Long>();
            items.add(item);
            proof.forEach(source -> items.add(source.item()));
            return items;
        }
    }

    // Select before checking the proof. A withheld answer must not uncover an older review or a partial count.
    private static final String LATEST = """
        WITH candidates AS (
          SELECT c.id,c.item_id,c.review_id,v.ordered_at,people.accounts,people.known,
            :reader=ANY(people.accounts) OR (k.responsible_role IS NULL
              AND people.absent) AS member,
            :admin AND v.audience='OPERATIONAL' AND bool_or(:reader<>ANY(people.accounts))
              OVER (PARTITION BY c.review_id,c.item_id) AS staff
          FROM reviews.review_check c
          JOIN public.review v ON v.workspace_id=c.workspace_id AND v.id=c.review_id AND v.item_id=c.item_id AND v.item_version=c.item_version
            AND v.kind='ITEM' AND v.status='COMPLETE' AND v.origin<>'TRIAL' AND\s""" + BoardAudience.REVIEW_V + """
          JOIN reviews.criterion k ON k.id=c.criterion_id AND k.workspace_id=c.workspace_id
          CROSS JOIN LATERAL (
            SELECT coalesce(array_agg(DISTINCT who.account_id) FILTER (WHERE who.account_id IS NOT NULL),
              ARRAY[]::bigint[]) AS accounts, count(*)=count(who.account_id) AS known, count(*)=0 AS absent
            FROM reviews.check_person p LEFT
        """ + AnswerPeople.ACCOUNT + """
            WHERE p.workspace_id=c.workspace_id AND p.check_id=c.id) people
          WHERE c.workspace_id=:workspace AND c.item_id IN (:items)
            AND NOT EXISTS (SELECT FROM reviews.review_check n WHERE n.workspace_id=c.workspace_id
              AND n.replaces_id=c.id AND n.review_id=c.review_id)),
        ranked AS (
          SELECT *,false AS historical,dense_rank() OVER (PARTITION BY item_id ORDER BY staff DESC,ordered_at DESC,review_id DESC) AS place
          FROM candidates WHERE staff OR member)
        """;

    private static final String ANSWERS = """
        SELECT c.workspace_id,c.item_id,c.review_id,c.recorded_at,r.staff,r.accounts,grant_run.run_id,c.id,q.question,c.status,
          c.inconclusive_reason,o.label,o.interpretation,c.value,c.total,k.unit,c.explanation,proof.sources,proof.connections,
          r.known AND (r.historical OR c.ended_at IS NULL) AND proof.intact AND (c.status='INCONCLUSIVE' OR proof.present)
            AND NOT EXISTS (
        """ + AnswerPeople.CHECK_LEAVES + """
          ) AS supported
        FROM ranked r JOIN reviews.review_check c ON c.id=r.id AND c.workspace_id=:workspace
        JOIN reviews.criterion k ON k.id=c.criterion_id AND k.workspace_id=c.workspace_id
        JOIN reviews.criterion_version q ON q.id=c.criterion_version_id AND q.workspace_id=c.workspace_id
        LEFT JOIN LATERAL (
          SELECT (array_agg(a.run_id))[1] AS run_id
          FROM reviews.review_coverage h JOIN public.review_assignment a
            ON a.workspace_id=h.workspace_id AND a.review_id=h.review_id
              AND a.workflow_version->>'id'=cast(h.workflow_version_id AS text)
              AND a.workflow_version->>'workflow'=k.workflow_key
          WHERE h.workspace_id=c.workspace_id AND h.item_id=c.item_id AND h.review_id=c.review_id
            AND h.criterion_id=c.criterion_id AND a.ended_at IS NOT NULL AND a.result_digest IS NOT NULL
          HAVING count(*)=1) grant_run ON true
        LEFT JOIN reviews.answer_option o ON o.criterion_version_id=c.criterion_version_id AND o.key=c.option_key
          AND o.workspace_id=c.workspace_id
        CROSS JOIN LATERAL (
          SELECT array_agg(e.item_id ORDER BY e.id) FILTER (WHERE e.item_id IS NOT NULL) AS sources,
            array_agg(e.connection_id ORDER BY e.id) FILTER (WHERE e.item_id IS NOT NULL) AS connections,
            count(*) FILTER (WHERE NOT e.is_requirement)>0 AS present,
            count(*) FILTER (WHERE e.item_id IS NULL OR e.quoted AND e.quote IS NULL
              OR e.connection_id IS DISTINCT FROM public.acting_connection(e.workspace_id,e.item_id))=0 AS intact
          FROM reviews.evidence e WHERE e.workspace_id=c.workspace_id AND e.check_id=c.id) proof
        """;

    private static final String BY_ID = """
        WITH ranked AS (
          SELECT c.id,true AS staff,true AS historical,people.accounts,people.known
          FROM reviews.review_check c
          JOIN public.review v ON v.workspace_id=c.workspace_id AND v.id=c.review_id
            AND v.item_id=c.item_id AND v.item_version=c.item_version
            AND v.kind='ITEM' AND v.origin<>'TRIAL' AND v.audience='OPERATIONAL'
          CROSS JOIN LATERAL (
            SELECT coalesce(array_agg(DISTINCT who.account_id) FILTER (WHERE who.account_id IS NOT NULL),
              ARRAY[]::bigint[]) AS accounts, count(*)=count(who.account_id) AS known
            FROM reviews.check_person p LEFT
        """ + AnswerPeople.ACCOUNT + """
            WHERE p.workspace_id=c.workspace_id AND p.check_id=c.id) people
          WHERE c.workspace_id=:workspace AND c.id IN (:checks))
        """;

    List<Answer> ofChecks(long workspace, Set<UUID> checks) {
        if (checks.isEmpty()) return List.of();
        return read(jdbc.sql(BY_ID + ANSWERS).param("workspace", workspace).param("checks", checks));
    }

    List<Answer> latest(long workspace, long reader, Collection<Long> items, boolean admin) {
        if (items.isEmpty()) return List.of();
        return read(jdbc.sql(LATEST + ANSWERS + " WHERE r.place=1 ORDER BY c.item_id,c.recorded_at,c.id")
                .param("workspace", workspace)
                .param("reader", reader)
                .param("items", items)
                .param("admin", admin));
    }

    private static List<Answer> read(JdbcClient.StatementSpec statement) {
        return statement
                .query((row, _) -> {
                    var item = row.getLong("item_id");
                    var sources = new HashSet<Source>();
                    var evidence = row.getArray("sources");
                    if (evidence != null) {
                        var ids = (Long[]) evidence.getArray();
                        var connections = (Long[]) row.getArray("connections").getArray();
                        for (int i = 0; i < ids.length; i++) sources.add(new Source(ids[i], connections[i]));
                    }
                    return new Answer(
                            row.getLong("workspace_id"),
                            item,
                            row.getObject("review_id", UUID.class),
                            row.getObject("run_id", UUID.class),
                            row.getTimestamp("recorded_at").toInstant(),
                            row.getBoolean("staff"),
                            Set.of((Long[]) row.getArray("accounts").getArray()),
                            Set.copyOf(sources),
                            row.getBoolean("supported"),
                            new WorkCheckDTO(
                                    row.getObject("id", UUID.class),
                                    row.getString("question"),
                                    row.getString("status"),
                                    row.getString("inconclusive_reason"),
                                    row.getString("label"),
                                    row.getString("interpretation"),
                                    row.getBigDecimal("value"),
                                    row.getBigDecimal("total"),
                                    row.getString("unit"),
                                    row.getString("explanation")));
                })
                .list();
    }
}
