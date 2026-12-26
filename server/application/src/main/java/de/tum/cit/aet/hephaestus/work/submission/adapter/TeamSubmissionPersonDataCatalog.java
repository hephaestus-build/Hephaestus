package de.tum.cit.aet.hephaestus.work.submission.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.HoldsWorkspaceRows;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * What a person submitted for review as a project team's work (ADR 0165). The work stays with the team (LF-BUILD-1
 * P3): an erasure deletes the person's notes and removes the person from each version they submitted, and the version
 * keeps its state, title and captured work. A workspace purge needs nothing here: the database deletes items and
 * versions with their project team.
 *
 * <p>The export fields hold the versions with their titles and extents and the person's own notes, and the captured
 * work only as ids, kinds and digests: the work is the team's and can hold other members' words. No route returns them
 * (ADR 0164); a request's preview counts the rows. The random source key is one of those ids, because it points at the
 * person's submission until an erasure. After it, the key stays with the team's work and names no person.
 *
 * <p>The stores are live: a version submitted between the preview and the request goes too. The note store runs before
 * the version store, because it finds the notes through the submitter that the version store removes. Both run before
 * the stores that delete memberships, empty team messages and clear decision authors. The captured work is listed
 * only, never erased.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({"team_item_version", "team_context", "team_snapshot", "team_element"})
public class TeamSubmissionPersonDataCatalog implements PersonDataCatalog.WorkStores {

    private static final String OF_A_SUBMITTED_VERSION = "EXISTS (SELECT 1 FROM team_item_version v"
            + " WHERE v.id=t.version_id AND v.workspace_id=t.workspace_id AND v.submitted_by=:account)";

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final WorkspaceLocks workspaces;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new Held(
                        "team_item_version",
                        "t.submitted_by=:account",
                        "id,workspace_id,item_id,sequence_number,submitted_at,state,expires_at,title,extent",
                        "submitted_by=NULL",
                        -135),
                new Held(
                        "team_context",
                        OF_A_SUBMITTED_VERSION,
                        "id,workspace_id,version_id,text,shared_with_review",
                        "",
                        -136),
                new Listed(
                        "team_snapshot",
                        OF_A_SUBMITTED_VERSION,
                        "id,workspace_id,version_id,snapshot_key,role,entry_route,media_type,content_sha256,source_key"),
                new Listed(
                        "team_element",
                        "EXISTS (SELECT 1 FROM team_snapshot s JOIN team_item_version v"
                                + " ON v.id=s.version_id AND v.workspace_id=s.workspace_id"
                                + " WHERE s.id=t.snapshot_id AND s.workspace_id=t.workspace_id"
                                + " AND v.submitted_by=:account)",
                        "id,workspace_id,snapshot_id,element_id,kind"));
    }

    /** A store that erases only after it holds the person's versions. */
    private final class Held extends LiveJdbcPersonDataStore implements HoldsWorkspaceRows {
        Held(String table, String predicate, String columns, String redaction, int order) {
            super(jdbc, mapper, table, table, predicate, columns, "id,workspace_id", redaction, order);
        }

        /**
         * Takes the workspace rows first, then the versions in id order, the order of every path that holds several, so
         * neither a workspace purge nor a removal can deadlock with the erasure.
         */
        @Override
        public void holdWorkspaceRows(PersonDataSelection selection, PersonScope frozenScope) {
            workspaces.holdForErasure(jdbc.query(
                    "SELECT DISTINCT workspace_id FROM team_item_version WHERE submitted_by=:account",
                    JdbcPersonDataStore.parameters(frozenScope, mapper),
                    (rs, row) -> rs.getLong(1)));
        }

        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            var person = JdbcPersonDataStore.parameters(frozenScope, mapper);
            holdWorkspaceRows(selection, frozenScope);
            jdbc.queryForList(
                    "SELECT id FROM team_item_version WHERE submitted_by=:account ORDER BY id FOR UPDATE",
                    person,
                    UUID.class);
            return super.erase(selection, frozenScope);
        }
    }

    /** Captured work of a submitted version: the team's, so it is listed for the person but never erased here. */
    private final class Listed extends LiveJdbcPersonDataStore {
        Listed(String table, String predicate, String columns) {
            super(jdbc, mapper, table, table, predicate, columns, "id,workspace_id", "", -133);
        }

        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            return 0;
        }
    }
}
