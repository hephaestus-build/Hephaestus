package de.tum.cit.aet.hephaestus.workspace.adapter;

import de.tum.cit.aet.hephaestus.core.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.core.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.core.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceLocks;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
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
                // A reader is one provider identity: the provider and its native subject. Listings add and remove
                // rows at any time, so the store is live: erasure also removes the current matches of the frozen
                // identities, and a request frozen before the store existed erases them without keys.
                new LiveJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "resource_reader",
                        "resource_reader",
                        "EXISTS(SELECT 1 FROM jsonb_to_recordset(CAST(:identities AS jsonb))"
                                + " i(\"providerId\" bigint,subject text,\"teamId\" text)"
                                + " WHERE i.\"providerId\"=t.provider_id AND i.subject=t.reader_native_id::text)",
                        "workspace_id,repository_to_monitor_id,provider_id,reader_native_id",
                        "workspace_id,repository_to_monitor_id,provider_id,reader_native_id",
                        "",
                        100),
                new PersonalSpacePersonDataStore(jdbc, mapper, personalSpaces));
    }

    /**
     * The person's memberships of team workspaces. The workspace rows go first: deleting a membership also ends the
     * person's team memberships and, with them, their submitted versions.
     */
    private final class Memberships extends JdbcPersonDataStore {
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
                    "workspace_id,account_id,role,role_source,hidden,review_selected,onboarding_seen_revision,public_activity_seen,joined_at,left_at",
                    "workspace_id,account_id",
                    "",
                    550);
        }

        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            workspaces.holdForErasure(jdbc.query(
                    "SELECT t.workspace_id FROM membership t WHERE " + OF_THE_PERSON,
                    parameters(frozenScope, mapper),
                    (rs, row) -> rs.getLong(1)));
            return super.erase(selection, frozenScope);
        }
    }
}
