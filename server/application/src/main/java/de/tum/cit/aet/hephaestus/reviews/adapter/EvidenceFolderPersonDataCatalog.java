package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.agentruns.spi.JobEvidence;
import de.tum.cit.aet.hephaestus.reviews.context.EvidenceErasureNotifications;
import de.tum.cit.aet.hephaestus.reviews.context.EvidenceFolderLease;
import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptCustody;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobLifecycleService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobStateConflictException;
import de.tum.cit.aet.hephaestus.reviews.job.SandboxGatewaySessions;
import de.tum.cit.aet.hephaestus.reviews.result.UnattributedResults;
import de.tum.cit.aet.hephaestus.reviews.review.CalibrationCleanup;
import de.tum.cit.aet.hephaestus.reviews.step.PrivateFeedbackCalls;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.work.spi.RecordedScmWork;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspacePurgeContributor;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.apache.commons.io.FileUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The receipts of people's data that review attempts copy into their folders. Erasure and purge mark a receipt
 * {@code ERASED} in PostgreSQL and notify {@link EvidenceErasureNotifications#CHANNEL}; every server then removes its own
 * folders of the receipt's job once its leases are released and removal succeeds ({@link #removeErasedFolders}).
 * No erasure waits for a server. {@link EvidenceCaptures} writes a receipt while an attempt captures, and
 * {@link EvidenceReceipts} reads them.
 *
 * <p>The steps of a review can quote what its copy holds, so a person's steps are those of the jobs whose receipts name
 * the person, also after the job ended.
 *
 * <p>Exact-person receipts span workspaces. Every job mutation also pins its workspace key.
 */
@Component
@PersonDataStores(
        value = {
            "person_evidence_copy",
            "review_attempt_input",
            "review_step",
            "calibration_capture",
            "calibration_session",
            "calibration_file"
        },
        dependents = @PersonDataStores.Dependent(table = "case_expectation", store = "calibration_capture"))
@ErasesColumns({
    "calibration_session.account_id",
    "calibration_capture.account_id",
    "review_step.reader_id",
    // The case of an expected answer goes for the admin who wrote the answer and for the person it is about.
    "case_expectation.about_account_id",
    "case_expectation.changed_by"
})
public class EvidenceFolderPersonDataCatalog implements PersonDataCatalog, JobEvidence, WorkspacePurgeContributor {
    public static final String COPY_AUTHORITY_UNAVAILABLE = "COPY_AUTHORITY_UNAVAILABLE";

    private static final Logger log = LoggerFactory.getLogger(EvidenceFolderPersonDataCatalog.class);

    private static final Pattern WORKSPACE_FOLDER = Pattern.compile("[1-9][0-9]{0,18}");

    /** The attempt that a job folder's entry belongs to: {@code <attempt>-…}, or {@code .<attempt>-…} while staged. */
    private static final Pattern ENTRY_ATTEMPT = Pattern.compile("\\.?([0-9]+)-");

    private final ObjectProvider<CalibrationCleanup> calibration;
    private final FabricLayout layout;
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate namedJdbc;
    private final ObjectMapper mapper;
    private final RecordedScmWork recordedWork;
    private final ObjectProvider<PrivateFeedbackCalls> privateCalls;
    private final ObjectProvider<ReviewAttemptCustody> custody;
    private final ObjectProvider<AgentSandboxes> sandboxes;
    private final ObjectProvider<SandboxGatewaySessions> sessions;
    private final ObjectProvider<ReviewJobLifecycleService> lifecycles;
    private final ObjectProvider<UnattributedResults> unattributed;

    public EvidenceFolderPersonDataCatalog(
            FabricLayout layout,
            JdbcTemplate jdbc,
            NamedParameterJdbcTemplate namedJdbc,
            ObjectMapper mapper,
            RecordedScmWork recordedWork,
            ObjectProvider<PrivateFeedbackCalls> privateCalls,
            ObjectProvider<ReviewAttemptCustody> custody,
            ObjectProvider<AgentSandboxes> sandboxes,
            ObjectProvider<SandboxGatewaySessions> sessions,
            ObjectProvider<ReviewJobLifecycleService> lifecycles,
            ObjectProvider<UnattributedResults> unattributed,
            ObjectProvider<CalibrationCleanup> calibration) {
        this.calibration = calibration;
        this.layout = layout;
        this.jdbc = jdbc;
        this.namedJdbc = namedJdbc;
        this.mapper = mapper;
        this.recordedWork = recordedWork;
        this.privateCalls = privateCalls;
        this.custody = custody;
        this.sandboxes = sandboxes;
        this.sessions = sessions;
        this.lifecycles = lifecycles;
        this.unattributed = unattributed;
    }

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new CaseCaptures(),
                new LiveJdbcPersonDataStore(
                        namedJdbc,
                        mapper,
                        "calibration_session",
                        "calibration_session",
                        "t.account_id=:account",
                        "id,workspace_id,workflow_key,case_id,source_run,created_at,stopped",
                        "id,workspace_id",
                        "") {
                    @Override
                    public List<JsonNode> export(PersonDataSelection selection, PersonScope person) {
                        var rows = super.export(selection, person);
                        var account = person.accountId();
                        if (account != null)
                            calibration.ifAvailable(service -> {
                                for (var row : rows) {
                                    if (row instanceof ObjectNode data)
                                        data.set(
                                                "inputs",
                                                service.inputs(
                                                        data.required("workspace_id")
                                                                .asLong(),
                                                        account,
                                                        UUID.fromString(data.required("id")
                                                                .asString())));
                                }
                            });
                        return rows;
                    }

                    @Override
                    public long erase(PersonDataSelection selection, PersonScope person) {
                        var account = person.accountId();
                        if (account != null) calibration.ifAvailable(c -> c.account(account));
                        return super.erase(selection, person);
                    }
                },
                new LiveJdbcPersonDataStore(
                        namedJdbc,
                        mapper,
                        "calibration_file",
                        "calibration_file",
                        "t.account_id=:account",
                        "id,workspace_id,capture_id",
                        "id,workspace_id",
                        ""),
                new PersonDataCatalog.Store() {
                    @Override
                    public String store() {
                        return "person_evidence_copy";
                    }

                    @Override
                    public PersonDataSelection select(PersonScope person) {
                        return selectCopies(person);
                    }

                    @Override
                    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
                        return selection.rows().stream()
                                .map(key -> {
                                    ObjectNode row = mapper.createObjectNode();
                                    row.put("jobId", key.columns().get("job_id"));
                                    row.put("copyId", key.columns().get("copy_id"));
                                    row.put("workspaceId", key.columns().get("workspace_id"));
                                    row.put("kind", "short-lived-review-evidence");
                                    return (JsonNode) row;
                                })
                                .toList();
                    }

                    @Override
                    public void prepareErasure(PersonDataSelection selection, PersonScope frozenScope) {
                        requestRemoval(selection);
                    }

                    @Override
                    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                        return clearErasedCopies(selection);
                    }
                },
                new PersonDataCatalog.Store() {
                    @Override
                    public String store() {
                        return "review_attempt_input";
                    }

                    // The captured work of the open jobs whose copies name the person: the same copies, as rows of a
                    // job.
                    @Override
                    public PersonDataSelection select(PersonScope person) {
                        var copies = selectCopies(person).rows().stream()
                                .map(key -> key.columns().get("copy_id"))
                                .toArray();
                        return new PersonDataSelection(jdbc.query(
                                """
                        SELECT DISTINCT i.job_id,i.workspace_id FROM review_attempt_input i
                        JOIN person_evidence_copy c ON c.job_id=i.job_id AND c.workspace_id=i.workspace_id
                        WHERE c.id=ANY(CAST(? AS uuid[])) ORDER BY i.job_id
                        """,
                                (rs, row) -> new PersonDataSelection.RowKey(
                                        Map.of("job_id", rs.getString(1), "workspace_id", rs.getString(2))),
                                new SqlArrayValue("text", copies)));
                    }

                    @Override
                    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
                        return selection.rows().stream()
                                .map(key -> {
                                    ObjectNode row = mapper.createObjectNode();
                                    row.put("jobId", key.columns().get("job_id"));
                                    row.put("workspaceId", key.columns().get("workspace_id"));
                                    row.put("kind", "captured-work-of-an-open-review");
                                    return (JsonNode) row;
                                })
                                .toList();
                    }

                    // The copies' erasure cancels the jobs and deletes these rows first; this deletes what remains.
                    @Override
                    public void prepareErasure(PersonDataSelection selection, PersonScope frozenScope) {}

                    @Override
                    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                        long count = 0;
                        for (var key : selection.rows())
                            count += jdbc.update(
                                    "DELETE FROM review_attempt_input WHERE job_id=? AND workspace_id=?",
                                    UUID.fromString(key.columns().get("job_id")),
                                    Long.parseLong(key.columns().get("workspace_id")));
                        return count;
                    }
                },
                new PersonDataCatalog.Store() {
                    @Override
                    public String store() {
                        return "review_step";
                    }

                    @Override
                    public PersonDataSelection select(PersonScope person) {
                        var jobs = selectCopies(person).rows().stream()
                                .map(key -> key.columns().get("job_id"))
                                .distinct()
                                .toArray();
                        var rows = new ArrayList<>(jdbc.query(
                                "SELECT job_id,workspace_id FROM public.review_steps_of_jobs(CAST(? AS uuid[]))"
                                        + " ORDER BY job_id",
                                (rs, row) -> new PersonDataSelection.RowKey(
                                        Map.of("job_id", rs.getString(1), "workspace_id", rs.getString(2))),
                                new SqlArrayValue("text", jobs)));
                        rows.addAll(jdbc.query(
                                "SELECT id,workspace_id FROM public.person_review_feedback_calls() ORDER BY id",
                                (rs, row) -> new PersonDataSelection.RowKey(
                                        Map.of("id", rs.getString(1), "workspace_id", rs.getString(2)))));
                        return new PersonDataSelection(rows);
                    }

                    @Override
                    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
                        var calls = selection.rows().stream()
                                .map(key -> key.columns().get("id"))
                                .filter(Objects::nonNull)
                                .collect(Collectors.toSet());
                        var exported = new ArrayList<JsonNode>();
                        if (frozenScope.accountId() != null && !calls.isEmpty())
                            for (var call : ownFeedbackCalls(frozenScope.accountId())) {
                                if (calls.contains(call.path("id").asString())) exported.add(call);
                            }
                        selection.rows().stream()
                                .filter(key -> key.columns().containsKey("job_id"))
                                .forEach(key -> {
                                    ObjectNode row = mapper.createObjectNode();
                                    row.put("jobId", key.columns().get("job_id"));
                                    row.put("workspaceId", key.columns().get("workspace_id"));
                                    row.put("kind", "review-steps");
                                    exported.add(row);
                                });
                        return List.copyOf(exported);
                    }

                    // As for the recorded inputs: the copies' erasure deletes these rows first.
                    @Override
                    public void prepareErasure(PersonDataSelection selection, PersonScope frozenScope) {}

                    @Override
                    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                        long count = Objects.requireNonNull(
                                jdbc.queryForObject("SELECT public.erase_person_review_feedback_calls()", Long.class));
                        for (var key : selection.rows()) {
                            if (!key.columns().containsKey("job_id")) continue;
                            count += eraseSteps(
                                    UUID.fromString(key.columns().get("job_id")),
                                    Long.parseLong(key.columns().get("workspace_id")));
                        }
                        return count;
                    }
                });
    }

    List<JsonNode> ownFeedbackCalls(long accountId) {
        record ExportedCall(UUID id, long workspace, JsonNode content) {}
        var calls = jdbc.query(
                """
                SELECT id,workspace_id,jsonb_build_object('id',id,'workspaceId',workspace_id,'jobId',job_id,
                                         'askedAt',asked_at,'content',content)::text
                FROM public.person_review_feedback_calls() ORDER BY asked_at,id
                """,
                (rs, row) -> new ExportedCall(
                        rs.getObject(1, UUID.class),
                        rs.getLong(2),
                        mapper.readTree(Objects.requireNonNull(rs.getString(3)))));
        var byWorkspace = calls.stream()
                .collect(Collectors.groupingBy(
                        ExportedCall::workspace, Collectors.mapping(ExportedCall::id, Collectors.toList())));
        var visible = new HashMap<Long, Set<UUID>>();
        byWorkspace.forEach((workspace, ids) ->
                visible.put(workspace, privateCalls.getObject().readable(workspace, accountId, ids)));
        return calls.stream()
                .filter(call -> visible.getOrDefault(call.workspace(), Set.of()).contains(call.id()))
                .map(ExportedCall::content)
                .toList();
    }

    void eraseOwnedCases(long account) {
        calibration.ifAvailable(c -> c.account(account));
        var scope = new PersonScope(account, List.of(), List.of());
        var cases = new CaseCaptures();
        cases.erase(cases.select(scope), scope);
    }

    boolean hasOwnedCases(long account) {
        var scope = new PersonScope(account, List.of(), List.of());
        return !new CaseCaptures().select(scope).rows().isEmpty();
    }

    /** Erasure reaches every copy of a person. Export intersects that selection with the owner's own rows. */
    private final class CaseCaptures extends JdbcPersonDataStore {
        CaseCaptures() {
            super(
                    namedJdbc,
                    EvidenceFolderPersonDataCatalog.this.mapper,
                    "calibration_capture",
                    "calibration_capture",
                    "t.account_id=:account",
                    "id,workspace_id,item_id,item_version,captured_at,expires_at,digest,note,note_edited_at,expected_outcome,expected_at",
                    "id,workspace_id",
                    "");
        }

        @Override
        public PersonDataSelection select(PersonScope person) {
            return new PersonDataSelection(EvidenceFolderPersonDataCatalog.this.jdbc.query(
                    """
                    SELECT workspace_id,id FROM public.person_calibration_captures(?,CAST(? AS jsonb),?,CAST(? AS jsonb))
                    """,
                    (rs, n) -> new PersonDataSelection.RowKey(
                            Map.of("workspace_id", rs.getString(1), "id", rs.getString(2))),
                    person.accountId(),
                    EvidenceFolderPersonDataCatalog.this.mapper.writeValueAsString(copyIdentities(person)),
                    new SqlArrayValue(
                            "bigint", recordedWork.commitRepositoriesOf(person).toArray()),
                    EvidenceFolderPersonDataCatalog.this.mapper.writeValueAsString(person.identities())));
        }

        @Override
        public List<JsonNode> export(PersonDataSelection selection, PersonScope person) {
            return exportMatchingScope(selection, person);
        }

        @Override
        public long erase(PersonDataSelection selection, PersonScope person) {
            if (selection.rows().isEmpty()) return 0;
            // One order across the selection, including trials that another admin owns. Never take a late
            // lock out of order. An erasure that encounters a new link retries with a fresh transaction.
            var selected = selection.rows().stream()
                    .map(key -> UUID.fromString(key.columns().get("id")))
                    .toArray();
            var locked = EvidenceFolderPersonDataCatalog.this.jdbc.queryForList(
                    """
                SELECT r.id FROM review r
                JOIN public.calibration_reviews(?) c ON r.workspace_id=c.workspace_id AND r.id=c.review_id
                ORDER BY r.id FOR UPDATE OF r
                """, UUID.class, new SqlArrayValue("uuid", selected));
            var current = EvidenceFolderPersonDataCatalog.this.jdbc.queryForList(
                    "SELECT review_id FROM public.calibration_reviews(?)",
                    UUID.class,
                    new SqlArrayValue("uuid", selected));
            if (!Set.copyOf(locked).containsAll(current))
                throw new ConcurrencyFailureException("The trials of the selected cases changed.");
            long count = 0;
            for (var entry : selection.rows().stream()
                    .collect(Collectors.groupingBy(
                            key -> key.columns().get("workspace_id"), TreeMap::new, Collectors.toList()))
                    .entrySet()) {
                var ids = entry.getValue().stream()
                        .map(key -> UUID.fromString(key.columns().get("id")))
                        .toArray();
                calibration.ifAvailable(c -> c.workspace(Long.parseLong(entry.getKey()), false));
                count += Objects.requireNonNull(EvidenceFolderPersonDataCatalog.this.jdbc.queryForObject(
                        "SELECT public.erase_calibration_captures(?,?)",
                        Long.class,
                        Long.parseLong(entry.getKey()),
                        new SqlArrayValue("uuid", ids)));
            }
            return count;
        }
    }

    private long eraseSteps(UUID jobId, long workspaceId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT public.erase_review_steps(?, CAST(? AS uuid[]))",
                Long.class,
                workspaceId,
                new SqlArrayValue("text", jobId.toString())));
    }

    // The sandbox ID contains no copied personal data and lets every reconcile retry physical removal.
    private long clearErasedCopies(PersonDataSelection selection) {
        if (!allRemoved(selection)) throw new IllegalStateException("A selected evidence copy is not erased");
        long count = 0;
        for (var key : selection.rows())
            count += jdbc.update(
                    """
                    UPDATE person_evidence_copy SET payload=jsonb_strip_nulls(jsonb_build_object('sandboxId',payload->'sandboxId'))
                    WHERE id=CAST(? AS uuid) AND job_id=? AND workspace_id=? AND state='ERASED'
                      AND payload-'sandboxId'<>'{}'::jsonb
                    """,
                    key.columns().get("copy_id"),
                    UUID.fromString(key.columns().get("job_id")),
                    Long.parseLong(key.columns().get("workspace_id")));
        return count;
    }

    private List<PersonCopyIdentity> copyIdentities(PersonScope person) {
        return jdbc.query(
                """
                SELECT p.type,p.server_url,i.subject,i."teamId"
                FROM jsonb_to_recordset(CAST(? AS jsonb)) AS i("providerId" bigint,subject text,"teamId" text)
                JOIN identity_provider_view p ON p.id=i."providerId"
                WHERE p.type=ANY(?)
                """,
                (rs, row) -> new PersonCopyIdentity(
                        Objects.requireNonNull(rs.getString(1)), Objects.requireNonNull(rs.getString(2)),
                        Objects.requireNonNull(rs.getString(3)), rs.getString(4)),
                mapper.writeValueAsString(person.identities()),
                new SqlArrayValue("text", PersonCopyIdentity.PROVIDER_TYPES.toArray()));
    }

    private PersonDataSelection selectCopies(PersonScope person) {
        return selectCopies(person, true);
    }

    private PersonDataSelection selectCopies(PersonScope person, boolean includeUnknown) {
        var parameters = new HashMap<>(JdbcPersonDataStore.parameters(person, mapper));
        var repositories = includeUnknown ? recordedWork.commitRepositoriesOf(person) : Set.<Long>of();
        parameters.put("includeUnknown", includeUnknown);
        parameters.put("repositories", new SqlArrayValue("bigint", repositories.toArray()));
        var identities = copyIdentities(person);
        parameters.put("copyIdentities", mapper.writeValueAsString(identities));
        return new PersonDataSelection(namedJdbc.query(
                """
                SELECT c.job_id,c.id,c.workspace_id FROM person_evidence_copy c
                WHERE c.payload<>'{}'::jsonb AND
                  (EXISTS(
                    SELECT 1 FROM jsonb_to_recordset(
                        COALESCE(c.payload->'identities','[]'::jsonb) || COALESCE(c.payload->'writers','[]'::jsonb))
                      AS k("providerType" text,"providerOrigin" text,subject text,"teamId" text)
                    JOIN jsonb_to_recordset(CAST(:copyIdentities AS jsonb))
                      AS i("providerType" text,"providerOrigin" text,subject text,"teamId" text)
                      ON i.subject=k.subject AND i."providerType"=k."providerType" AND i."providerOrigin"=k."providerOrigin"
                    WHERE COALESCE(k."teamId",'')=COALESCE(i."teamId",'') OR (i."providerType"='OUTLINE' AND i."teamId" IS NULL))
                    OR (:includeUnknown AND EXISTS(SELECT 1 FROM jsonb_array_elements_text(COALESCE(c.payload->'repositories','[]'::jsonb)) repository_id
                        WHERE repository_id.value::bigint=ANY(:repositories))))
                ORDER BY c.job_id,c.id
                """,
                parameters,
                (rs, row) -> new PersonDataSelection.RowKey(Map.of(
                        "job_id", rs.getString(1), "copy_id", rs.getString(2), "workspace_id", rs.getString(3)))));
    }

    /**
     * Removes the receipts of review jobs that retention deleted. Once the job row is gone, no result reaches its
     * receipt (the review item's job reference is cleared), so the receipt vouches for nothing and keeps identities
     * without a purpose. A receipt that still names a sandbox stays until physical deletion succeeds.
     * Each server removes the folders of a job without its row in its next reconcile pass.
     *
     * @return the larger number of receipts retired or deleted, so a full batch asks for another
     */
    public int retireReceiptsOfDeletedJobs(int batchSize) {
        int retired = jdbc.update("""
            UPDATE person_evidence_copy SET state='ERASED',
              payload=jsonb_strip_nulls(jsonb_build_object('sandboxId',payload->'sandboxId'))
            WHERE id IN (SELECT c.id FROM person_evidence_copy c
              WHERE NOT EXISTS(SELECT 1 FROM review_job j WHERE j.id=c.job_id AND j.workspace_id=c.workspace_id)
                AND c.payload->>'sandboxId' IS NOT NULL AND c.state<>'ERASED' LIMIT ?)
            """, batchSize);
        int deleted = jdbc.update("""
            DELETE FROM person_evidence_copy WHERE id IN (
              SELECT c.id FROM person_evidence_copy c
              WHERE NOT EXISTS(SELECT 1 FROM review_job j WHERE j.id=c.job_id AND j.workspace_id=c.workspace_id)
                AND c.payload->>'sandboxId' IS NULL
              LIMIT ?)
            """, batchSize);
        return Math.max(retired, deleted);
    }

    /** Erases the workspace's copies in its purge transaction; each server removes its folders after the commit. */
    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        jdbc.update(
                "UPDATE person_evidence_copy SET state='ERASED', payload=jsonb_strip_nulls(jsonb_build_object('sandboxId',payload->'sandboxId')) WHERE workspace_id=?",
                workspaceId);
        jdbc.update("DELETE FROM review_attempt_input WHERE workspace_id=?", workspaceId);
        notifyErased();
    }

    @Override
    public int getOrder() {
        return -60;
    }

    /**
     * Every job whose inputs contain the exact subject, including developerless proof and copied
     * inputs. Selection uses retained custody even after the job row expires. Receipts remain until
     * physical cleanup is acknowledged.
     */
    public Set<UUID> jobsContaining(PersonScope person) {
        return selectCopies(person, false).rows().stream()
                .map(key -> UUID.fromString(key.columns().get("job_id")))
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * The results of other developers that go with the person because they are about a change that the person wrote and
     * nothing tells who made the change that they read. A receipt or a copy record names nobody for them.
     */
    public Set<UUID> resultsWithoutMakers(PersonScope person) {
        return unattributed.getObject().of(person);
    }

    @Override
    public void eraseJobEvidence(Set<UUID> jobIds) {
        var selection = new PersonDataSelection(jdbc.query(
                """
                SELECT c.job_id,c.id,c.workspace_id FROM person_evidence_copy c
                WHERE c.job_id=ANY(?) ORDER BY c.job_id,c.id
                """,
                (rs, row) -> new PersonDataSelection.RowKey(
                        Map.of("job_id", rs.getString(1), "copy_id", rs.getString(2), "workspace_id", rs.getString(3))),
                new SqlArrayValue("uuid", jobIds.toArray())));
        requestRemoval(selection);
    }

    /**
     * Marks the selected copies erased, then cancels their open jobs and deletes their captured work and their steps. From
     * then on, no attempt can admit or retain the copies or store a step, and only {@link #removeErasedFolders} removes
     * the folders of their jobs, in a later reconcile pass once leases are released. The copies are erased before the
     * jobs stop, so an attempt that a cancellation ends never finds its folder unclaimed: its release and the sweep leave
     * the folder to erasure, which removes and counts it.
     */
    private void requestRemoval(PersonDataSelection selection) {
        var jobs = new LinkedHashMap<UUID, Long>();
        for (var key : selection.rows())
            jobs.putIfAbsent(
                    UUID.fromString(key.columns().get("job_id")),
                    Long.parseLong(key.columns().get("workspace_id")));
        for (var key : selection.rows())
            jdbc.update(
                    """
                    UPDATE person_evidence_copy SET state='ERASED'
                    WHERE id=CAST(? AS uuid) AND job_id=? AND workspace_id=? AND state<>'ERASED'
                    """,
                    key.columns().get("copy_id"),
                    UUID.fromString(key.columns().get("job_id")),
                    Long.parseLong(key.columns().get("workspace_id")));
        jobs.forEach((jobId, workspaceId) -> {
            if (running(jobId, workspaceId)) {
                try {
                    lifecycles.getObject().cancel(workspaceId, jobId);
                } catch (ReviewJobStateConflictException raced) {
                    if (running(jobId, workspaceId)) throw raced;
                }
            }
            jdbc.update("DELETE FROM review_attempt_input WHERE job_id=? AND workspace_id=?", jobId, workspaceId);
            eraseSteps(jobId, workspaceId);
        });
        if (!jobs.isEmpty()) notifyErased();
    }

    /** Sends the wake-up in the caller's transaction, so PostgreSQL delivers it only if the erasure commits. */
    private void notifyErased() {
        jdbc.queryForObject(
                "SELECT 1 FROM (SELECT pg_notify(?, '')) sent", Integer.class, EvidenceErasureNotifications.CHANNEL);
    }

    /**
     * The given jobs that have an erased copy, keyed by job id with their workspace. Their folders are erasure's to
     * remove ({@link #removeErasedFolders}); no other cleanup touches them.
     */
    public Set<UUID> erasedJobs(Map<UUID, Long> jobs) {
        if (jobs.isEmpty()) return Set.of();
        var ids = new ArrayList<UUID>(jobs.keySet());
        return Set.copyOf(jdbc.queryForList(
                """
                SELECT DISTINCT c.job_id FROM person_evidence_copy c
                JOIN unnest(CAST(? AS uuid[]), CAST(? AS bigint[])) AS f(job_id, workspace_id)
                  ON f.job_id=c.job_id AND f.workspace_id=c.workspace_id
                WHERE c.state='ERASED'
                """,
                UUID.class,
                new SqlArrayValue("uuid", ids.toArray()),
                new SqlArrayValue("bigint", ids.stream().map(jobs::get).toArray())));
    }

    private boolean running(UUID jobId, long workspaceId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM review_job WHERE id=? AND workspace_id=? AND status IN ('QUEUED','RUNNING'))",
                Boolean.class,
                jobId,
                workspaceId));
    }

    /** A receipt that retention deleted is removed too. */
    private boolean allRemoved(PersonDataSelection selection) {
        for (var key : selection.rows()) {
            Boolean remains = jdbc.queryForObject(
                    """
                    SELECT EXISTS(SELECT 1 FROM person_evidence_copy WHERE job_id=? AND workspace_id=?
                      AND id=CAST(? AS uuid) AND state<>'ERASED')
                    """,
                    Boolean.class,
                    UUID.fromString(key.columns().get("job_id")),
                    Long.parseLong(key.columns().get("workspace_id")),
                    key.columns().get("copy_id"));
            if (Boolean.TRUE.equals(remains)) return false;
        }
        return true;
    }

    /**
     * Removes this server's folders of every job with an erased copy, except the folder of the attempt that the job runs
     * now if that attempt has a copy that is not erased, and stops a sandbox that this server runs for such a job. It
     * releases the inputs and closes the archive that this server holds only when it read the job as neither queued nor
     * running: a claim of a queued job after this read can already hold new ones. The reconcile pass runs it every 30
     * seconds and on each {@link EvidenceErasureNotifications} wake-up. Held leases and failed removal defer cleanup to
     * a later pass; an erasure commit has no physical-deletion deadline.
     *
     * @return the job folders it removed erased attempts from, and those it could not remove them from now
     */
    public ErasedFolders removeErasedFolders() {
        var local = new HashMap<>(localJobFolders());
        // A startup sweep can remove the attempt folder before its sandbox and gateway archive are removed.
        AgentSandboxes sandboxOwner = sandboxes.getIfAvailable();
        SandboxGatewaySessions gateway = sessions.getIfAvailable();
        var archives = gateway == null ? Set.<UUID>of() : gateway.jobIds();
        jdbc.query(
                "SELECT job_id,workspace_id FROM person_evidence_copy WHERE state='ERASED'"
                        + " AND ((? AND payload->>'sandboxId' IS NOT NULL) OR job_id=ANY(?))",
                (RowCallbackHandler)
                        rs -> local.put(Objects.requireNonNull(rs.getObject(1, UUID.class)), rs.getLong(2)),
                sandboxOwner != null,
                new SqlArrayValue("uuid", archives.toArray()));
        if (local.isEmpty()) return new ErasedFolders(0, 0);
        var erased = new HashMap<UUID, Set<String>>();
        var erasedSandboxes = new HashMap<UUID, List<UUID>>();
        var openJobs = new HashSet<UUID>();
        var jobIds = new ArrayList<UUID>(local.keySet());
        jdbc.query(
                """
                SELECT c.job_id,
                  ARRAY(SELECT DISTINCT e.payload->>'sandboxId' FROM person_evidence_copy e WHERE e.job_id=c.job_id
                    AND e.workspace_id=c.workspace_id AND e.state='ERASED'
                    AND e.payload->>'sandboxId' IS NOT NULL) AS sandboxes,
                  ARRAY(SELECT l.payload->>'attempt' FROM person_evidence_copy l
                    JOIN review_job j ON j.id=l.job_id AND j.workspace_id=l.workspace_id
                    WHERE l.job_id=c.job_id AND l.workspace_id=c.workspace_id AND l.state IN ('CAPTURING','READY')
                      AND j.status='RUNNING' AND CAST(j.attempt AS text)=l.payload->>'attempt') AS live,
                  EXISTS(SELECT 1 FROM review_job j WHERE j.id=c.job_id AND j.workspace_id=c.workspace_id
                    AND j.status IN ('QUEUED','RUNNING')) AS open
                FROM person_evidence_copy c
                JOIN unnest(CAST(? AS uuid[]), CAST(? AS bigint[])) AS f(job_id, workspace_id)
                  ON f.job_id=c.job_id AND f.workspace_id=c.workspace_id
                WHERE c.state='ERASED'
                GROUP BY c.job_id, c.workspace_id
                """,
                (RowCallbackHandler) rs -> {
                    var live = new HashSet<String>();
                    var sandboxIds = new ArrayList<UUID>();
                    for (Object sandbox : (Object[]) rs.getArray(2).getArray())
                        sandboxIds.add(UUID.fromString(sandbox.toString()));
                    erasedSandboxes.put(Objects.requireNonNull(rs.getObject(1, UUID.class)), sandboxIds);
                    for (Object attempt : (Object[]) rs.getArray(3).getArray())
                        if (attempt != null) live.add(attempt.toString());
                    erased.put(Objects.requireNonNull(rs.getObject(1, UUID.class)), live);
                    if (rs.getBoolean(4)) openJobs.add(rs.getObject(1, UUID.class));
                },
                new SqlArrayValue("uuid", jobIds.toArray()),
                new SqlArrayValue("bigint", jobIds.stream().map(local::get).toArray()));
        int removed = 0;
        int remaining = 0;
        for (var entry : erased.entrySet()) {
            UUID jobId = entry.getKey();
            long workspaceId = Objects.requireNonNull(local.get(jobId));
            try {
                var sandboxIds = Objects.requireNonNull(erasedSandboxes.get(jobId));
                if (sandboxOwner != null) {
                    for (UUID sandboxId : sandboxIds) {
                        try {
                            sandboxOwner.release(workspaceId, sandboxId);
                            jdbc.update(
                                    "UPDATE person_evidence_copy SET payload=payload-'sandboxId'"
                                            + " WHERE job_id=? AND workspace_id=? AND state='ERASED' AND payload->>'sandboxId'=?",
                                    jobId,
                                    workspaceId,
                                    sandboxId.toString());
                        } catch (RuntimeException failure) {
                            log.warn("Could not remove an erased evidence sandbox: sandboxId={}", sandboxId, failure);
                            remaining++;
                        }
                    }
                }
                // An attempt that this server holds keeps the folder's lease until its inputs are released.
                ReviewAttemptCustody held = custody.getIfAvailable();
                if (held != null && !openJobs.contains(jobId)) held.releaseJob(jobId);
                var acquired = EvidenceFolderLease.tryAcquire(layout.root(), workspaceId, jobId);
                if (acquired.isEmpty()) {
                    remaining++;
                    continue;
                }
                var lease = acquired.get();
                try (lease) {
                    if (gateway != null && !openJobs.contains(jobId)) {
                        try {
                            gateway.closeJob(jobId);
                        } catch (RuntimeException failure) {
                            log.warn("Could not remove an erased evidence archive: jobId={}", jobId, failure);
                            remaining++;
                        }
                    }
                    if (removeErasedAttempts(workspaceId, jobId, entry.getValue())) removed++;
                }
            } catch (IOException | RuntimeException failure) {
                log.warn("Could not remove an erased evidence folder: jobId={}", jobId, failure);
                remaining++;
            }
        }
        return new ErasedFolders(removed, remaining);
    }

    /**
     * One pass of {@link #removeErasedFolders}.
     *
     * @param remaining erased copies that this server could not remove: cleanup succeeds only once this is 0
     */
    public record ErasedFolders(int removed, int remaining) {}

    /** The job folders under this server's jobs root, by job id, with their workspace. */
    private Map<UUID, Long> localJobFolders() {
        Path jobs = layout.jobsRoot();
        if (!Files.isDirectory(jobs, LinkOption.NOFOLLOW_LINKS)) return Map.of();
        var folders = new HashMap<UUID, Long>();
        try (var workspaces = Files.list(jobs)) {
            for (Path workspace : workspaces.toList()) {
                String workspaceName = String.valueOf(workspace.getFileName());
                if (!WORKSPACE_FOLDER.matcher(workspaceName).matches()) continue;
                try (var entries = Files.list(workspace)) {
                    for (Path job : entries.toList()) {
                        try {
                            folders.put(
                                    UUID.fromString(String.valueOf(job.getFileName())), Long.parseLong(workspaceName));
                        } catch (IllegalArgumentException notAJob) {
                            log.debug("Skipping an entry outside the job folder format: path={}", job, notAJob);
                        }
                    }
                } catch (NoSuchFileException removedUnderTheWalk) {
                    log.debug(
                            "An evidence workspace folder was removed during the sweep: path={}",
                            workspace,
                            removedUnderTheWalk);
                }
            }
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        return folders;
    }

    /**
     * Deletes each entry of the job's folder that is not of a live attempt: attempt folders, their staging folders
     * and transcripts. An entry that names no attempt goes too. The emptied job folder goes last.
     *
     * @return whether anything was deleted
     */
    private boolean removeErasedAttempts(long workspaceId, UUID jobId, Set<String> liveAttempts) throws IOException {
        Path folder = layout.jobsRoot().resolve(Long.toString(workspaceId)).resolve(jobId.toString());
        if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) return false;
        boolean removed = false;
        try (var entries = Files.list(folder)) {
            for (Path entry : entries.toList()) {
                var attempt = ENTRY_ATTEMPT.matcher(String.valueOf(entry.getFileName()));
                if (attempt.lookingAt() && liveAttempts.contains(attempt.group(1))) continue;
                FileUtils.forceDelete(entry.toFile());
                removed = true;
            }
        }
        try (var remaining = Files.list(folder)) {
            if (remaining.findAny().isEmpty()) Files.deleteIfExists(folder);
        }
        return removed;
    }
}
