package de.tum.cit.aet.hephaestus.reviews.evidence;

import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Spot;
import java.sql.Types;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The exact sources of a Check, Finding or dispute, with the people whose words they contain. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ReviewEvidence {
    private final JdbcClient jdbc;
    private final JsonMapper json;

    /**
     * @param subject whether it is the place that its Finding is about
     * @param people the {@code provider_user} of each writer of the quote
     */
    public record Proof(
            String kind,
            boolean subject,
            long itemId,
            String version,
            @Nullable String partType,
            @Nullable String partKey,
            @Nullable String side,
            @Nullable Integer startLine,
            @Nullable Integer endLine,
            @Nullable String quote,
            @Nullable String quoteBefore,
            @Nullable String quoteAfter,
            @Nullable String sourceDigest,
            @Nullable String searchText,
            @Nullable String searchRelation,
            @Nullable Integer searchedCount,
            List<Long> people) {
        public Proof {
            people = List.copyOf(people);
        }

        public Proof asSubject() {
            return new Proof(
                    kind,
                    true,
                    itemId,
                    version,
                    partType,
                    partKey,
                    side,
                    startLine,
                    endLine,
                    quote,
                    quoteBefore,
                    quoteAfter,
                    sourceDigest,
                    searchText,
                    searchRelation,
                    searchedCount,
                    people);
        }

        /** The part that the evidence is from. A search is from no part. */
        @Nullable
        public Spot cited() {
            return partType == null || !kind.equals("LOCATION") ? null : new Spot(itemId, partType, partKey);
        }
    }

    public record Evidence(
            @Nullable UUID checkId,
            @Nullable UUID findingVersionId,
            @Nullable UUID disputeId,
            int ordinal,
            boolean requirement,
            UUID id,
            Proof proof) {}

    public static void add(List<Evidence> all, @Nullable UUID check, @Nullable UUID finding, List<Proof> proofs) {
        int ordinal = 0;
        for (var proof : proofs)
            all.add(new Evidence(check, finding, null, ordinal++, false, UUID.randomUUID(), proof));
    }

    public void record(long workspace, List<Evidence> evidence) {
        if (evidence.isEmpty()) return;
        var rows = json.writeValueAsString(evidence);
        jdbc.sql("""
                INSERT INTO reviews.evidence(id,workspace_id,check_id,finding_version_id,dispute_id,ordinal,kind,is_subject,
                    is_requirement,item_id,version,connection_id,part_type,part_key,side,start_line,end_line,quote,
                    quote_before,quote_after,source_digest,search_text,search_relation,searched_count)
                SELECT r.id,:workspace,r."checkId",r."findingVersionId",r."disputeId",r.ordinal,p.kind,p.subject,
                    r.requirement,p."itemId",p.version,public.acting_connection(:workspace,p."itemId"),p."partType",p."partKey",
                    p.side,p."startLine",p."endLine",
                    p.quote,p."quoteBefore",p."quoteAfter",p."sourceDigest",p."searchText",p."searchRelation",
                    p."searchedCount"
                FROM jsonb_to_recordset(cast(:rows AS jsonb)) AS r(id uuid,"checkId" uuid,"findingVersionId" uuid,
                    "disputeId" uuid,ordinal int,requirement boolean,proof jsonb)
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

    public void copyFinding(long workspace, UUID from, UUID to) {
        copyEvidence(workspace, "finding_version_id", to, "e.finding_version_id=:from", from, null);
    }

    public void copyCheck(long workspace, UUID from, UUID to, @Nullable UUID dispute) {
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
                  INSERT INTO reviews.evidence(id,workspace_id,%s,ordinal,kind,is_subject,is_requirement,note,item_id,version,
                      connection_id,part_type,part_key,side,start_line,end_line,quote,quote_before,quote_after,
                      source_digest,search_text,search_relation,searched_count)
                  SELECT copy,workspace_id,:to,place,kind,is_subject,is_requirement,note,item_id,version,connection_id,part_type,
                      part_key,side,start_line,end_line,quote,quote_before,quote_after,source_digest,search_text,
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

    public static Map<Spot, String> digests(JsonNode evidence) {
        var digests = new HashMap<Spot, String>();
        for (var one : evidence)
            if (one.hasNonNull("digest"))
                digests.put(spot(one), one.required("digest").asString());
        return digests;
    }

    public static Spot spot(JsonNode place) {
        return new Spot(
                place.required("item").asLong(),
                place.required("partType").asString(),
                place.path("partKey").asString(null));
    }
}
