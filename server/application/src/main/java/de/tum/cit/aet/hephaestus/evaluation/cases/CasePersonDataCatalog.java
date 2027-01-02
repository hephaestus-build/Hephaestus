package de.tum.cit.aet.hephaestus.evaluation.cases;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecordedScmWork;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.runs.TrialLocks;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.CaseAbsorption;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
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
        value = "evaluation_case",
        dependents = @PersonDataStores.Dependent(table = "case_expectation", store = "evaluation_case"))
@ErasesColumns({
    "evaluation_case.account_id",
    // The case of an expected answer goes for the admin who wrote the answer and for the person it is about.
    "case_expectation.about_account_id",
    "case_expectation.changed_by"
})
public class CasePersonDataCatalog implements PersonDataCatalog, CaseAbsorption {
    private final Expectations expectations;
    private final TrialLocks locks;
    private final ObjectProvider<CalibrationCleanup> calibration;
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate namedJdbc;
    private final ObjectMapper mapper;
    private final RecordedScmWork recordedWork;

    public CasePersonDataCatalog(
            Expectations expectations,
            TrialLocks locks,
            JdbcTemplate jdbc,
            NamedParameterJdbcTemplate namedJdbc,
            ObjectMapper mapper,
            RecordedScmWork recordedWork,
            ObjectProvider<CalibrationCleanup> calibration) {
        this.calibration = calibration;
        this.expectations = expectations;
        this.locks = locks;
        this.jdbc = jdbc;
        this.namedJdbc = namedJdbc;
        this.mapper = mapper;
        this.recordedWork = recordedWork;
    }

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(new Cases());
    }

    @Override
    public void eraseOwnedCases(long account) {
        calibration.ifAvailable(c -> c.account(account));
        var scope = new PersonScope(account, List.of(), List.of());
        var cases = new Cases();
        cases.erase(cases.select(scope), scope);
    }

    @Override
    public boolean hasOwnedCases(long account) {
        var scope = new PersonScope(account, List.of(), List.of());
        return !new Cases().select(scope).rows().isEmpty();
    }

    /** Erasure reaches every copy of a person. Export intersects that selection with the owner's own rows. */
    private final class Cases extends JdbcPersonDataStore {
        Cases() {
            super(
                    namedJdbc,
                    CasePersonDataCatalog.this.mapper,
                    "evaluation_case",
                    "evaluation_case",
                    "t.account_id=:account",
                    "id,workspace_id,item_id,item_version,captured_at,note,note_edited_at",
                    "id,workspace_id",
                    "");
        }

        @Override
        public PersonDataSelection select(PersonScope person) {
            return new PersonDataSelection(CasePersonDataCatalog.this.jdbc.query(
                    """
                    SELECT workspace_id,id FROM public.person_evaluation_cases(?,CAST(? AS jsonb),?,CAST(? AS jsonb))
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
            var rows = exportMatchingScope(selection, person);
            var account = person.accountId();
            if (account == null) return List.of();
            var owned = rows.stream()
                    .collect(Collectors.groupingBy(
                            row -> row.path("workspace_id").asLong()));
            owned.forEach((workspace, cases) -> {
                var ids = cases.stream()
                        .map(row -> UUID.fromString(row.path("id").asString()))
                        .toList();
                var answers = OrganizationJobs.workspace(workspace)
                        .call(() -> expectations.authored(workspace, account, ids));
                for (var row : cases) {
                    var id = UUID.fromString(row.path("id").asString());
                    if (row instanceof ObjectNode saved)
                        saved.set(
                                "expectations",
                                CasePersonDataCatalog.this.mapper.valueToTree(answers.getOrDefault(id, List.of())));
                }
            });
            return rows;
        }

        @Override
        public long erase(PersonDataSelection selection, PersonScope person) {
            if (selection.rows().isEmpty()) return 0;
            locks.hold(selection.rows().stream()
                    .map(key -> UUID.fromString(key.columns().get("id")))
                    .toList());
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
                        "SELECT public.erase_evaluation_cases(?,?)",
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
                SELECT p.type,p.id,i.subject,i."teamId"
                FROM jsonb_to_recordset(CAST(? AS jsonb)) AS i("serverId" bigint,subject text,"teamId" text)
                JOIN integration_server_view p ON p.id=i."serverId"
                WHERE p.type=ANY(?)
                """,
                (rs, row) -> new PersonCopyIdentity(
                        Objects.requireNonNull(rs.getString(1)), rs.getLong(2),
                        Objects.requireNonNull(rs.getString(3)), rs.getString(4)),
                mapper.writeValueAsString(person.identities()),
                new SqlArrayValue("text", PersonCopyIdentity.PROVIDER_TYPES.toArray()));
    }
}
