package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Reads of the receipts of the copies that earlier releases captured: the custody of copied history, who wrote
 * a copied source, and the check of identities against erasure controls. {@link EvidenceFolderPersonDataCatalog} erases the receipts.
 */
@Component
public class EvidenceReceipts {
    /** Whether a receipt indexes the receipts of every job whose rows its capture copied. */
    static final String DEPENDENCIES = "dependencies";

    static final String COMPLETE = "COMPLETE";

    /**
     * The people whose AI choice the capture asked, because it copied their words or changes. The seal adds the writers
     * of the captures that it takes over, who need not be among {@code identities}.
     */
    static final String WRITERS = "writers";

    /** What the copy holds; a receipt without it vouches for no recorded file. */
    static final String COPY = "copy";

    private final FabricLayout layout;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final PersonDataCopyFence fence;

    public EvidenceReceipts(FabricLayout layout, JdbcTemplate jdbc, ObjectMapper mapper, PersonDataCopyFence fence) {
        this.layout = layout;
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.fence = fence;
    }

    record Dependencies(
            boolean complete,
            List<JsonNode> identities,
            List<JsonNode> repositories,
            List<JsonNode> sourceJobIds,
            DependencyCounts counts) {}

    /**
     * What one dependency assessment read. Jobs are the distinct direct source jobs whose rows were copied; receipts
     * are their rows, and one job can own several. A receipt that is not READY and a READY receipt whose dependencies
     * are not COMPLETE are counted apart, never both.
     */
    record DependencyCounts(
            int sourceJobs,
            int sourceJobsWithoutReceipts,
            int receipts,
            int notReadyReceipts,
            int unvouchedReadyReceipts) {}

    Dependencies dependencies(JdbcOperations controls, long workspaceId, Collection<UUID> sources) {
        if (sources.isEmpty())
            return new Dependencies(true, List.of(), List.of(), List.of(), new DependencyCounts(0, 0, 0, 0, 0));
        return dependencies(sources, receipts(controls, workspaceId, sources), null);
    }

    private List<SourceReceipt> receipts(JdbcOperations controls, long workspaceId, Collection<UUID> sources) {
        return controls.query(
                """
                SELECT job_id,state,payload::text,id FROM person_evidence_copy
                WHERE workspace_id=? AND job_id=ANY(?)
                """,
                (rs, row) -> new SourceReceipt(
                        Objects.requireNonNull(rs.getObject(1, UUID.class)),
                        Objects.requireNonNull(rs.getString(2)),
                        mapper.readTree(Objects.requireNonNull(rs.getString(3))),
                        Objects.requireNonNull(rs.getObject(4, UUID.class))),
                workspaceId,
                new SqlArrayValue("uuid", sources.toArray()));
    }

    /**
     * A receipt that is still {@code CAPTURING} published no copy, so no result rests on it: its server died, or it
     * captures now. It counts only for a job without another receipt, which stays incomplete, and for {@code capturing}.
     *
     * @param capturing the copy whose capture asks, or null when none does
     */
    Dependencies dependencies(Collection<UUID> sources, List<SourceReceipt> found, @Nullable UUID capturing) {
        var ended = found.stream()
                .filter(receipt -> !receipt.state().equals("CAPTURING"))
                .map(SourceReceipt::jobId)
                .collect(Collectors.toSet());
        var receipts = found.stream()
                .filter(receipt -> !receipt.state().equals("CAPTURING")
                        || !ended.contains(receipt.jobId())
                        || receipt.id().equals(capturing))
                .toList();
        var covered = receipts.stream().map(SourceReceipt::jobId).collect(Collectors.toSet());
        boolean complete = covered.containsAll(sources)
                && receipts.stream()
                        .allMatch(receipt -> receipt.state().equals("READY")
                                && COMPLETE.equals(
                                        receipt.payload().path(DEPENDENCIES).asString()));
        var identities = new ArrayList<JsonNode>();
        var repositories = new ArrayList<JsonNode>();
        var sourceJobIds = new ArrayList<JsonNode>();
        int notReady = 0;
        int unvouched = 0;
        for (var receipt : receipts) {
            if (!receipt.state().equals("READY")) notReady++;
            else if (!COMPLETE.equals(receipt.payload().path(DEPENDENCIES).asString())) unvouched++;
            receipt.payload().path("identities").forEach(identities::add);
            receipt.payload().path("repositories").forEach(repositories::add);
            receipt.payload().path("copiedJobs").forEach(sourceJobIds::add);
        }
        var requested = Set.copyOf(sources);
        var counts = new DependencyCounts(
                requested.size(),
                (int) requested.stream().filter(job -> !covered.contains(job)).count(),
                receipts.size(),
                notReady,
                unvouched);
        return new Dependencies(complete, identities, repositories, sourceJobIds, counts);
    }

    /**
     * Keeps known privacy controls even when retained copy authority is incomplete.
     *
     * @param capturing the copy whose capture asks, or null when none does
     */
    public HistoryCustody custody(long workspaceId, List<UUID> producingJobs, @Nullable UUID capturing) {
        if (producingJobs.isEmpty()) return new HistoryCustody(false, false, List.of(), List.of(), List.of());
        try (var admission = fence.capture()) {
            var retained =
                    dependencies(producingJobs, receipts(admission.jdbc(), workspaceId, producingJobs), capturing);
            var identities = identities(retained);
            return custody(producingJobs, retained, identities, isSuppressed(identities, admission.jdbc()));
        }
    }

    /**
     * {@link #custody} of each producing job on its own, decided under one fence and in a fixed number of queries
     * however many jobs a read checks: one for their receipts and one for the erasure controls of their identities.
     */
    public Map<UUID, HistoryCustody> custodyOfEach(long workspaceId, Collection<UUID> producingJobs) {
        var jobs = List.copyOf(new LinkedHashSet<>(producingJobs));
        if (jobs.isEmpty()) return Map.of();
        try (var admission = fence.capture()) {
            var receipts = receipts(admission.jdbc(), workspaceId, jobs).stream()
                    .collect(Collectors.groupingBy(SourceReceipt::jobId));
            Map<UUID, Dependencies> retained = new LinkedHashMap<>();
            Map<UUID, List<PersonCopyIdentity>> identities = new HashMap<>();
            for (var job : jobs) {
                var dependencies = dependencies(List.of(job), receipts.getOrDefault(job, List.of()), null);
                retained.put(job, dependencies);
                identities.put(job, identities(dependencies));
            }
            var blocked = suppressionControls(
                    identities.values().stream()
                            .flatMap(List::stream)
                            .distinct()
                            .toList(),
                    admission.jdbc());
            Map<UUID, HistoryCustody> custody = new LinkedHashMap<>();
            retained.forEach((job, dependencies) -> {
                var named = Objects.requireNonNull(identities.get(job));
                custody.put(job, custody(List.of(job), dependencies, named, isSuppressed(named, blocked)));
            });
            return custody;
        }
    }

    private List<PersonCopyIdentity> identities(Dependencies retained) {
        return retained.identities().stream()
                .map(identity -> mapper.convertValue(identity, PersonCopyIdentity.class))
                .toList();
    }

    private static HistoryCustody custody(
            List<UUID> producingJobs, Dependencies retained, List<PersonCopyIdentity> identities, boolean suppressed) {
        boolean refused = retained.counts().notReadyReceipts() > 0 || suppressed;
        var sourceJobIds = new LinkedHashSet<>(producingJobs);
        retained.sourceJobIds().stream()
                .map(node -> UUID.fromString(node.asString()))
                .forEach(sourceJobIds::add);
        return new HistoryCustody(
                retained.complete() && !refused,
                refused,
                identities,
                retained.repositories().stream()
                        .map(JsonNode::longValue)
                        .distinct()
                        .toList(),
                List.copyOf(sourceJobIds));
    }

    record SourceReceipt(UUID jobId, String state, JsonNode payload, UUID id) {}

    /**
     * The {@link #WRITERS} of the latest capture up to {@code attempt}. Empty when no attempt captured, or an
     * erasure took the receipt: the custody checks decide about those.
     */
    public List<PersonCopyIdentity> writers(UUID jobId, long workspaceId, int attempt) {
        return jdbc
                .query(
                        """
                        SELECT payload::text FROM person_evidence_copy
                        WHERE job_id=? AND workspace_id=? AND state='READY'
                          AND CAST(payload->>'attempt' AS integer) <= ?
                        ORDER BY CAST(payload->>'attempt' AS integer) DESC LIMIT 1
                        """,
                        (rs, row) -> writers(mapper.readTree(Objects.requireNonNull(rs.getString(1)))),
                        jobId,
                        workspaceId,
                        attempt)
                .stream()
                .flatMap(writers -> Stream.of(mapper.convertValue(writers, PersonCopyIdentity[].class)))
                .map(PersonCopyIdentity::person)
                .distinct()
                .toList();
    }

    /**
     * A receipt from before the capture marked writers names them only among its {@code identities}. Every person in it
     * then counts as a writer: it cannot tell a writer from a person whom the capture only names.
     */
    static JsonNode writers(JsonNode receipt) {
        var writers = receipt.path(WRITERS);
        return writers.isArray() ? writers : receipt.path("identities");
    }

    public boolean isSuppressed(List<PersonCopyIdentity> identities) {
        return isSuppressed(identities, jdbc);
    }

    public boolean isSuppressed(List<PersonCopyIdentity> identities, JdbcOperations controls) {
        if (identities.isEmpty()) return false;
        return isSuppressed(identities, suppressionControls(identities, controls));
    }

    List<PersonCopyIdentity> suppressionControls(List<PersonCopyIdentity> identities, JdbcOperations controls) {
        if (identities.isEmpty()) return List.of();
        return controls.query(
                """
                SELECT DISTINCT p.type,p.server_url,s.provider_user_key,NULLIF(s.provider_team_id,'')
                FROM person_view s JOIN identity_provider_view p ON s.provider_id=p.id
                WHERE s.refuses_records AND s.provider_user_key=ANY(?) AND p.type=ANY(?)
                """,
                (rs, row) -> new PersonCopyIdentity(
                        Objects.requireNonNull(rs.getString(1)), Objects.requireNonNull(rs.getString(2)),
                        Objects.requireNonNull(rs.getString(3)), rs.getString(4)),
                new SqlArrayValue(
                        "text",
                        identities.stream()
                                .map(PersonCopyIdentity::subject)
                                .distinct()
                                .toArray()),
                new SqlArrayValue("text", PersonCopyIdentity.PROVIDER_TYPES.toArray()));
    }

    static boolean isSuppressed(List<PersonCopyIdentity> identities, List<PersonCopyIdentity> blocked) {
        return blocked.stream()
                .anyMatch(control -> identities.stream()
                        .anyMatch(identity -> control.providerType().equals(identity.providerType())
                                && control.providerOrigin().equals(identity.providerOrigin())
                                && control.subject().equals(identity.subject())
                                && (Objects.equals(control.teamId(), identity.teamId())
                                        || (control.providerType().equals("OUTLINE") && control.teamId() == null))));
    }
}
