package de.tum.cit.aet.hephaestus.practices.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The practice versions that the person created or published. A request spans workspaces and keeps its account binding, so it
 * reaches the publications only through the functions that compare the bound account.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({"practice_version", "practice_version_publication", "workflow_decision"})
@ErasesColumns({"practice_version_publication.published_by_account_id", "workflow_decision.admin_id"})
public class PracticePublicationPersonDataCatalog implements PersonDataCatalog {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "practice_version",
                        "practice_version",
                        "t.created_by_account_id=:account",
                        "id,workspace_id,practice_id,number,name,created_by_account_id,created_at",
                        "id,workspace_id",
                        "created_by_account_id=NULL"),
                new Publications(jdbc, mapper),
                new LiveJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "workflow_decision",
                        "workflow_decision",
                        "t.admin_id=:account",
                        "workspace_id,workflow_key,revision,changed_at",
                        "workspace_id,workflow_key,revision",
                        "") {
                    // Clearing the actor removes the row from the account's SELECT policy.
                    @Override
                    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                        var account = frozenScope.accountId();
                        if (account == null) return 0;
                        return Objects.requireNonNull(PracticePublicationPersonDataCatalog.this.jdbc.queryForObject(
                                "SELECT public.erase_person_workflow_decisions() WHERE public.current_owner_account()=:account",
                                Map.of("account", account),
                                Long.class));
                    }
                });
    }

    private record Publications(NamedParameterJdbcTemplate jdbc, ObjectMapper mapper)
            implements PersonDataCatalog.Store {
        @Override
        public String store() {
            return "practice_version_publication";
        }

        /** Live: the person can publish until the erasure closes the account. */
        @Override
        public boolean selectionMustStayUnchanged() {
            return false;
        }

        @Override
        public PersonDataSelection select(PersonScope scope) {
            return new PersonDataSelection(jdbc.query(
                    "SELECT p.practice_version_id, p.workspace_id FROM public.person_practice_publications() p"
                            + " ORDER BY p.practice_version_id",
                    (rs, row) -> new PersonDataSelection.RowKey(Map.of(
                            "practice_version_id", Long.toString(rs.getLong(1)),
                            "workspace_id", Long.toString(rs.getLong(2))))));
        }

        @Override
        public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
            if (selection.rows().isEmpty()) return List.of();
            return jdbc.query(
                    "SELECT jsonb_build_object('practice_version_id', p.practice_version_id, 'workspace_id', p.workspace_id,"
                            + " 'practice_id', p.practice_id, 'compared_version_id', p.compared_version_id,"
                            + " 'published_at', p.published_at, 'channel', p.channel, 'test_state', p.test_state,"
                            + " 'expectation', p.expectation, 'reason', p.reason)::text"
                            + " FROM public.person_practice_publications() p WHERE p.practice_version_id = ANY(:ids)"
                            + " ORDER BY p.practice_version_id",
                    Map.of(
                            "ids",
                            new SqlArrayValue(
                                    "bigint",
                                    selection.rows().stream()
                                            .map(row -> Long.valueOf(Objects.requireNonNull(
                                                    row.columns().get("practice_version_id"))))
                                            .toArray())),
                    (rs, row) -> mapper.readTree(Objects.requireNonNull(rs.getString(1))));
        }

        /** Clears the person from every publication, also from one that came after the admission. */
        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            return Objects.requireNonNull(
                    jdbc.queryForObject("SELECT public.erase_person_practice_publications()", Map.of(), Long.class));
        }
    }
}
