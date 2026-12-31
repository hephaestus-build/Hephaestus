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
import de.tum.cit.aet.hephaestus.reviews.result.UnattributedResults;
import de.tum.cit.aet.hephaestus.reviews.review.CalibrationCleanup;
import de.tum.cit.aet.hephaestus.work.spi.RecordedScmWork;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** The saved cases of admins and the captured work in them. */
@Component
@PersonDataStores(
        value = {
            "calibration_capture",
            "calibration_session",
            "calibration_file"
        },
        dependents = @PersonDataStores.Dependent(table = "case_expectation", store = "calibration_capture"))
@ErasesColumns({
    "calibration_session.account_id",
    "calibration_capture.account_id",
    // The case of an expected answer goes for the admin who wrote the answer and for the person it is about.
    "case_expectation.about_account_id",
    "case_expectation.changed_by"
})
public class CasePersonDataCatalog implements PersonDataCatalog {
    private final ObjectProvider<CalibrationCleanup> calibration;
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate namedJdbc;
    private final ObjectMapper mapper;
    private final RecordedScmWork recordedWork;
    private final ObjectProvider<UnattributedResults> unattributed;

    public CasePersonDataCatalog(
            JdbcTemplate jdbc,
            NamedParameterJdbcTemplate namedJdbc,
            ObjectMapper mapper,
            RecordedScmWork recordedWork,
            ObjectProvider<UnattributedResults> unattributed,
            ObjectProvider<CalibrationCleanup> calibration) {
        this.calibration = calibration;
        this.jdbc = jdbc;
        this.namedJdbc = namedJdbc;
        this.mapper = mapper;
        this.recordedWork = recordedWork;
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
                        ""));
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
                    CasePersonDataCatalog.this.mapper,
                    "calibration_capture",
                    "calibration_capture",
                    "t.account_id=:account",
                    "id,workspace_id,item_id,item_version,captured_at,expires_at,digest,note,note_edited_at,expected_outcome,expected_at",
                    "id,workspace_id",
                    "");
        }

        @Override
        public PersonDataSelection select(PersonScope person) {
            return new PersonDataSelection(CasePersonDataCatalog.this.jdbc.query(
                    """
                    SELECT workspace_id,id FROM public.person_calibration_captures(?,CAST(? AS jsonb),?,CAST(? AS jsonb))
                    """,
                    (rs, n) -> new PersonDataSelection.RowKey(
                            Map.of("workspace_id", rs.getString(1), "id", rs.getString(2))),
                    person.accountId(),
                    CasePersonDataCatalog.this.mapper.writeValueAsString(copyIdentities(person)),
                    new SqlArrayValue(
                            "bigint", recordedWork.commitRepositoriesOf(person).toArray()),
                    CasePersonDataCatalog.this.mapper.writeValueAsString(person.identities())));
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
            var locked = CasePersonDataCatalog.this.jdbc.queryForList(
                    """
                SELECT r.id FROM review r
                JOIN public.calibration_reviews(?) c ON r.workspace_id=c.workspace_id AND r.id=c.review_id
                ORDER BY r.id FOR UPDATE OF r
                """, UUID.class, new SqlArrayValue("uuid", selected));
            var current = CasePersonDataCatalog.this.jdbc.queryForList(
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
                count += Objects.requireNonNull(CasePersonDataCatalog.this.jdbc.queryForObject(
                        "SELECT public.erase_calibration_captures(?,?)",
                        Long.class,
                        Long.parseLong(entry.getKey()),
                        new SqlArrayValue("uuid", ids)));
            }
            return count;
        }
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

    /**
     * The results of other developers that go with the person because they are about a change that the person wrote and
     * nothing tells who made the change that they read. No copy record names anybody for them.
     */
    public Set<UUID> resultsWithoutMakers(PersonScope person) {
        return unattributed.getObject().of(person);
    }
}
