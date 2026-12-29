package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.reviews.context.CopyContents;
import de.tum.cit.aet.hephaestus.reviews.context.KeptCopy;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Reads of the receipts that {@link EvidenceCaptures} writes: whether a receipt still vouches for an attempt's
 * inputs, the custody of copied history, and the copy admission that a reader holds against erasure. It also holds
 * the assessment of copied source jobs' receipts and the check of identities against erasure controls, which
 * captures use too. {@link EvidenceFolderPersonDataCatalog} erases the receipts.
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

    /** What the copy holds ({@link CopyContents}); a receipt without it vouches for no recorded file. */
    static final String COPY = "copy";

    /**
     * Names the attempt of a capture that published nothing, in place of {@code attempt}. Every question about an
     * attempt's receipt reads {@code attempt}, so none of them takes this receipt for the attempt's own.
     */
    static final String ABORTED_ATTEMPT = "abortedAttempt";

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

    /** Closed custody refusal, distinct from a temporarily unavailable source or database transport failure. */
    @NamedInterface(name = "evidence", propagate = false)
    public static class CopyUnavailableException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public CopyUnavailableException(String reason) {
            super(reason);
        }

        public CopyUnavailableException(String reason, Throwable cause) {
            super(reason, cause);
        }
    }

    /** Whether a server may keep the attempt's debug transcript. */
    public enum TraceCustody {
        /** The attempt's READY receipt indexes every person its copied rows may name. */
        INDEXED,
        /** The receipt is READY, but a copied row depends on a receipt that cannot vouch for its own copies. */
        UNINDEXED_DEPENDENCY,
        /** No READY receipt exists for the attempt: it was erased or purged. */
        NOT_HELD
    }

    public TraceCustody traceCustody(UUID jobId, long workspaceId, int attempt) {
        var dependencies = jdbc.queryForList("""
                SELECT COALESCE(payload->>'dependencies','') FROM person_evidence_copy
                WHERE job_id=? AND workspace_id=? AND state='READY' AND payload->>'attempt'=?
                """, String.class, jobId, workspaceId, Integer.toString(attempt));
        if (dependencies.size() != 1) return TraceCustody.NOT_HELD;
        return COMPLETE.equals(dependencies.getFirst()) ? TraceCustody.INDEXED : TraceCustody.UNINDEXED_DEPENDENCY;
    }

    /**
     * The receipt of an attempt's capture, only if it is ready and indexes every person its copied rows may name: the
     * one receipt that can vouch for inputs retained from that attempt.
     */
    public Optional<UUID> completeReceipt(UUID jobId, long workspaceId, int attempt) {
        return jdbc
                .query(
                        """
                        SELECT id FROM person_evidence_copy
                        WHERE job_id=? AND workspace_id=? AND state='READY'
                          AND payload->>'attempt'=? AND payload->>'dependencies'=?
                        """,
                        (rs, row) -> Objects.requireNonNull(rs.getObject(1, UUID.class)),
                        jobId,
                        workspaceId,
                        Integer.toString(attempt),
                        COMPLETE)
                .stream()
                .findFirst();
    }

    /**
     * Holds copy admission until the caller's READ_COMMITTED transaction commits, then answers whether the original
     * receipt still vouches for inputs read from the attempt's folder: READY, COMPLETE, held by that attempt or a later
     * one, and naming no person erased since. Called before the caller takes any work or job lock, as erasure orders
     * them. Bytes read before an erasure began are kept only if this answers true, and an erasure that begins after
     * waits for the commit and then finds the job through this receipt. The fence's own hold requires that transaction.
     */
    public boolean holdVouchingReceipt(UUID copyId, UUID jobId, long workspaceId, int attempt) {
        holdCopyAdmission();
        return vouchingReceipt(jdbc, copyId, jobId, workspaceId, attempt) != null;
    }

    /**
     * The current copy of the job, which a later attempt may take over: published, naming no person erased since, and
     * indexing every person whom its copied rows may name. A copy whose lineage is incomplete serves only the attempt
     * that captured it.
     */
    public Optional<KeptCopy> currentCopy(ReviewJob job) {
        return jdbc
                .query(
                        """
                        SELECT c.id, c.payload::text,
                          ARRAY(SELECT DISTINCT i.practice_id FROM review_item i WHERE i.workspace_id=j.workspace_id
                            AND i.review_id=j.review_id AND i.job_id=j.id AND i.evidence_copy_id=c.id) AS practices
                        FROM review_job j JOIN person_evidence_copy c
                          ON c.id=j.evidence_copy_id AND c.workspace_id=j.workspace_id AND c.job_id=j.id
                        WHERE j.id=? AND j.workspace_id=? AND c.state='READY'
                          AND c.payload->>'dependencies'=? AND c.payload->'copy' IS NOT NULL
                        """,
                        (rs, row) -> {
                            var payload = mapper.readTree(Objects.requireNonNull(rs.getString(2)));
                            var identities = List.of(
                                    mapper.convertValue(payload.path("identities"), PersonCopyIdentity[].class));
                            if (isSuppressed(identities, jdbc)) return Optional.<KeptCopy>empty();
                            return Optional.of(new KeptCopy(
                                    Objects.requireNonNull(rs.getObject(1, UUID.class)),
                                    mapper.treeToValue(payload.path(COPY), CopyContents.class),
                                    List.of(mapper.convertValue(writers(payload), PersonCopyIdentity[].class)),
                                    Set.of((Long[]) rs.getArray(3).getArray())));
                        },
                        job.getId(),
                        job.getWorkspaceId(),
                        COMPLETE)
                .stream()
                .flatMap(Optional::stream)
                .findFirst();
    }

    /** Whether this attempt began copying, even if it published nothing or its server died before it did. */
    public boolean hasAttemptCapture(ReviewJob job) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                """
                SELECT EXISTS (SELECT 1 FROM person_evidence_copy
                WHERE job_id=? AND workspace_id=? AND COALESCE(payload->>'attempt',payload->>'abortedAttempt')=?)
                """, Boolean.class, job.getId(), job.getWorkspaceId(), Integer.toString(job.getAttempt())));
    }

    /** Restores only a live capture, while erasure cannot revoke its receipt or remove its recorded bytes. */
    public <T> T withLiveAttempt(ReviewJob job, Supplier<T> restore) {
        try (var admission = layout.spool().capture(job.getWorkspaceId(), fence::capture)) {
            if (!vouchesForLiveAttempt(admission.jdbc(), job.getId(), job.getWorkspaceId(), job.getAttempt()))
                throw new CopyUnavailableException("The attempt's captured inputs are no longer held");
            return restore.get();
        }
    }

    /** Holds the existing copy/erasure fence before a recovery transaction takes any job lock. */
    public void holdCopyAdmission() {
        fence.holdForCapture();
    }

    /** As {@link #holdCopyAdmission}, or false at once while an erasure holds the fence. */
    public boolean tryHoldCopyAdmission() {
        return fence.tryHoldForCapture();
    }

    /**
     * The still-owning admitting attempt may finish from the capture it received. Incomplete copied-job lineage
     * prevents retaining or recovering its inputs, not this live writer. Its READY receipt must still be unique
     * and name no suppressed identity. Admission asks under copy admission, before its job lock. A folder rebuild asks
     * with no lock, and asks again when the rebuild fails.
     */
    public boolean vouchesForLiveAttempt(UUID jobId, long workspaceId, int attempt) {
        return vouchesForLiveAttempt(jdbc, jobId, workspaceId, attempt);
    }

    private boolean vouchesForLiveAttempt(JdbcOperations controls, UUID jobId, long workspaceId, int attempt) {
        var payloads = controls.query(
                """
                SELECT payload::text FROM person_evidence_copy
                WHERE job_id=? AND workspace_id=? AND state='READY' AND payload->>'attempt'=?
                """,
                (rs, row) -> mapper.readTree(Objects.requireNonNull(rs.getString(1))),
                jobId,
                workspaceId,
                Integer.toString(attempt));
        if (payloads.size() != 1 || !payloads.getFirst().path("identities").isArray()) return false;
        List<PersonCopyIdentity> identities;
        try {
            identities =
                    List.of(mapper.convertValue(payloads.getFirst().path("identities"), PersonCopyIdentity[].class));
        } catch (RuntimeException malformedIdentities) {
            return false;
        }
        return !isSuppressed(identities, controls);
    }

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

    /** A durable original receipt can vouch for retained inputs, whichever server wrote them. */
    public boolean vouchesForOriginalCopy(UUID copyId, UUID jobId, long workspaceId, int attempt) {
        return vouchingReceipt(jdbc, copyId, jobId, workspaceId, attempt) != null;
    }

    /** What an original receipt says about its attempt's retained inputs. */
    @NamedInterface(name = "evidence", propagate = false)
    public enum OriginalCopy {
        /** The receipt vouches for the inputs. */
        VOUCHES,
        /** An erasure took the receipt, or an erasure restricted a person whom it names. */
        ERASED,
        /** The receipt no longer vouches for another reason, such as an incomplete copied-job lineage. */
        GONE
    }

    /**
     * What the original receipt says about the inputs that {@code attempt} retained from it, from the same reads that
     * {@link #vouchesForOriginalCopy} makes. Retention marks the receipts of deleted jobs erased too, so a marked
     * receipt without its job is gone, not erased.
     */
    public OriginalCopy originalCopy(UUID copyId, UUID jobId, long workspaceId, int attempt) {
        var rows = jdbc.query(
                """
                SELECT c.state, c.payload::text,
                  c.state='READY' AND CAST(c.payload->>'attempt' AS integer)>=? AND c.payload->>'dependencies'=?,
                  EXISTS(SELECT 1 FROM review_job j WHERE j.id=c.job_id AND j.workspace_id=c.workspace_id)
                FROM person_evidence_copy c
                WHERE c.id=CAST(? AS uuid) AND c.job_id=? AND c.workspace_id=?
                """,
                (rs, row) -> new ReceiptState(
                        Objects.requireNonNull(rs.getString(1)),
                        mapper.readTree(Objects.requireNonNull(rs.getString(2))),
                        rs.getBoolean(3),
                        rs.getBoolean(4)),
                attempt,
                COMPLETE,
                copyId.toString(),
                jobId,
                workspaceId);
        if (rows.size() != 1) return OriginalCopy.GONE;
        var receipt = rows.getFirst();
        if (receipt.state().equals("ERASED")) return receipt.jobKept() ? OriginalCopy.ERASED : OriginalCopy.GONE;
        if (!receipt.vouchable()) return OriginalCopy.GONE;
        var identities = List.of(mapper.convertValue(receipt.payload().path("identities"), PersonCopyIdentity[].class));
        return isSuppressed(identities, jdbc) ? OriginalCopy.ERASED : OriginalCopy.VOUCHES;
    }

    private record ReceiptState(String state, JsonNode payload, boolean vouchable, boolean jobKept) {}

    /**
     * The original receipt's payload, only while it still vouches for the inputs that {@code attempt} retained from it. A
     * later attempt of the job can have taken the copy over since ({@link EvidenceCaptures#adoptCopy}), and the receipt
     * then names that one.
     */
    @Nullable
    JsonNode vouchingReceipt(JdbcOperations controls, UUID copyId, UUID jobId, long workspaceId, int attempt) {
        var payloads = controls.query(
                """
                SELECT payload::text FROM person_evidence_copy
                WHERE id=CAST(? AS uuid) AND job_id=? AND workspace_id=? AND state='READY'
                  AND CAST(payload->>'attempt' AS integer)>=? AND payload->>'dependencies'=?
                """,
                (rs, row) -> mapper.readTree(Objects.requireNonNull(rs.getString(1))),
                copyId.toString(),
                jobId,
                workspaceId,
                attempt,
                COMPLETE);
        if (payloads.size() != 1) return null;
        JsonNode original = payloads.getFirst();
        var identities = List.of(mapper.convertValue(original.path("identities"), PersonCopyIdentity[].class));
        return isSuppressed(identities, controls) ? null : original;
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
