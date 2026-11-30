package de.tum.cit.aet.hephaestus.integration.submission.adapter;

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
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * What a person submitted for review as a project team's work (ADR 0165). An erasure ends every version that the person
 * submitted, whatever its state, and removes the person and the title from it; the database deletes the version's
 * content, and a job deletes the review results that rest on it. A workspace purge needs nothing here: the database
 * deletes items and versions with their project team.
 *
 * <p>The export fields hold the versions with their titles and the person's own notes, and the captured work only as
 * ids, kinds and digests: the work is the team's and can hold other members' words. No route returns them
 * (ADR 0164); a request's preview counts the rows.
 *
 * <p>The stores are live: a version submitted between the preview and the request goes too. The version store ends all
 * of the person's versions in one statement, before the stores that delete memberships, empty team messages and clear
 * decision authors. The content stores then have nothing to delete.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({"team_item_version", "team_context", "team_snapshot", "team_element"})
public class TeamSubmissionPersonDataCatalog implements PersonDataCatalog {

    private static final String OF_A_SUBMITTED_VERSION = "EXISTS (SELECT 1 FROM team_item_version v"
            + " WHERE v.id=t.version_id AND v.workspace_id=t.workspace_id AND v.submitted_by=:account)";

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final WorkspaceLocks workspaces;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new Versions(),
                new Content(
                        "team_context", OF_A_SUBMITTED_VERSION, "id,workspace_id,version_id,text,shared_with_review"),
                new Content(
                        "team_snapshot",
                        OF_A_SUBMITTED_VERSION,
                        "id,workspace_id,version_id,snapshot_key,role,entry_route,media_type,content_sha256"),
                new Content(
                        "team_element",
                        "EXISTS (SELECT 1 FROM team_snapshot s JOIN team_item_version v"
                                + " ON v.id=s.version_id AND v.workspace_id=s.workspace_id"
                                + " WHERE s.id=t.snapshot_id AND s.workspace_id=t.workspace_id"
                                + " AND v.submitted_by=:account)",
                        "id,workspace_id,snapshot_id,element_id,kind"));
    }

    /** Ends every version that the person submitted. */
    private final class Versions extends LiveJdbcPersonDataStore {
        Versions() {
            super(
                    jdbc,
                    mapper,
                    "team_item_version",
                    "team_item_version",
                    "t.submitted_by=:account",
                    "id,workspace_id,item_id,sequence_number,submitted_at,state,expires_at,title",
                    "id,workspace_id",
                    "state='ERASED',submitted_by=NULL,title=NULL",
                    -135);
        }

        /**
         * Takes the workspace rows first, then the versions in id order, the order of every path that holds several, so
         * neither a workspace purge nor a removal can deadlock with the update.
         */
        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            var person = JdbcPersonDataStore.parameters(frozenScope, mapper);
            workspaces.holdForErasure(jdbc.query(
                    "SELECT DISTINCT workspace_id FROM team_item_version WHERE submitted_by=:account",
                    person,
                    (rs, row) -> rs.getLong(1)));
            jdbc.queryForList(
                    "SELECT id FROM team_item_version WHERE submitted_by=:account ORDER BY id FOR UPDATE",
                    person,
                    UUID.class);
            return super.erase(selection, frozenScope);
        }
    }

    /**
     * Content of a submitted version, listed but never deleted here: the database deletes it when its version ends, and
     * refuses a delete while the version is available.
     */
    private final class Content extends LiveJdbcPersonDataStore {
        Content(String table, String predicate, String columns) {
            super(jdbc, mapper, table, table, predicate, columns, "id,workspace_id", "", -133);
        }

        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            return 0;
        }
    }
}
