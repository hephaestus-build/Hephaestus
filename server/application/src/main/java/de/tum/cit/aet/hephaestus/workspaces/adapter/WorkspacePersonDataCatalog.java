package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.HoldsWorkspaceRows;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({"membership", "workspace_onboarding_settings", "workspace", "resource_reader"})
// The membership store selects team memberships; the personal space store deletes the space and its owner's membership.
@ErasesColumns({"membership.account_id", "workspace.personal_account_id"})
public class WorkspacePersonDataCatalog implements PersonDataCatalog {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final PersonalSpaceErasureAdapter personalSpaces;
    private final WorkspaceLocks workspaces;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new Memberships(),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "workspace_onboarding_settings",
                        "workspace_onboarding_settings",
                        "FALSE",
                        "workspace_id,enabled,required_connection_ids,revision",
                        "workspace_id",
                        "",
                        0),
                new Readers(),
                new PersonalSpacePersonDataStore(jdbc, mapper, personalSpaces));
    }

    /** The four keys are the entire export. Recheck the frozen identities across workspaces before exporting. */
    private final class Readers implements PersonDataCatalog.Store {
        @Override
        public String store() {
            return "resource_reader";
        }

        @Override
        public int getOrder() {
            return 100;
        }

        @Override
        public boolean selectionMustStayUnchanged() {
            return false;
        }

        @Override
        public PersonDataSelection select(PersonScope scope) {
            return new PersonDataSelection(jdbc.query(
                    "SELECT * FROM public.repository_reader_keys(CAST(:identities AS jsonb)) ORDER BY 1,2,3,4",
                    JdbcPersonDataStore.parameters(scope, mapper),
                    (rs, row) -> new PersonDataSelection.RowKey(Map.of(
                            "workspace_id", Long.toString(rs.getLong(1)),
                            "repository_to_monitor_id", Long.toString(rs.getLong(2)),
                            "provider_id", Long.toString(rs.getLong(3)),
                            "reader_native_id", Long.toString(rs.getLong(4))))));
        }

        @Override
        public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
            if (selection.rows().isEmpty()) return List.of();
            return jdbc.query(
                    """
                    SELECT to_jsonb(r)::text FROM public.repository_reader_keys(CAST(:identities AS jsonb)) r
                    JOIN jsonb_to_recordset(CAST(:keys AS jsonb)) k(workspace_id bigint, repository_to_monitor_id bigint,
                        provider_id bigint, reader_native_id bigint)
                    USING (workspace_id, repository_to_monitor_id, provider_id, reader_native_id)
                    ORDER BY r.workspace_id, r.repository_to_monitor_id, r.provider_id, r.reader_native_id
                    """,
                    Map.of(
                            "identities",
                            mapper.writeValueAsString(frozenScope.identities()),
                            "keys",
                            mapper.writeValueAsString(selection.rows().stream()
                                    .map(PersonDataSelection.RowKey::columns)
                                    .toList())),
                    (rs, row) -> mapper.readTree(Objects.requireNonNull(rs.getString(1))));
        }

        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            // A listing can arrive after selection. Remove all current matches, even for an older request without keys.
            return Objects.requireNonNull(jdbc.queryForObject(
                    "SELECT public.erase_repository_readers(CAST(:identities AS jsonb))",
                    JdbcPersonDataStore.parameters(frozenScope, mapper),
                    Long.class));
        }
    }

    /**
     * The person's memberships of team workspaces. The workspace rows go first: deleting a membership also ends the
     * person's team memberships and, with them, their submitted versions.
     */
    private final class Memberships extends JdbcPersonDataStore implements HoldsWorkspaceRows {
        // A personal space is the owner's alone: PersonalSpacePersonDataStore exports it and disposes of it whole.
        private static final String OF_THE_PERSON = "t.account_id=:account AND NOT EXISTS (SELECT 1 FROM workspace w"
                + " WHERE w.id=t.workspace_id AND w.kind='PERSONAL')";

        Memberships() {
            super(
                    jdbc,
                    mapper,
                    "membership",
                    "membership",
                    OF_THE_PERSON,
                    "workspace_id,account_id,role,role_source,hidden,review_selected,onboarding_seen_revision,get_started_hidden_at,public_activity_seen,joined_at,left_at,last_left_at,never_joined",
                    "workspace_id,account_id",
                    "",
                    550);
        }

        @Override
        public void holdWorkspaceRows(PersonDataSelection selection, PersonScope frozenScope) {
            workspaces.holdForErasure(jdbc.query(
                    "SELECT t.workspace_id FROM membership t WHERE " + OF_THE_PERSON,
                    parameters(frozenScope, mapper),
                    (rs, row) -> rs.getLong(1)));
        }

        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            holdWorkspaceRows(selection, frozenScope);
            return super.erase(selection, frozenScope);
        }
    }
}
