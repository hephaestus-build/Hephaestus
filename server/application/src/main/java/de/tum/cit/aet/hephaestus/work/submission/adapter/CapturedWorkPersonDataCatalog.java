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
 * The work that a person captured for a private review (ADR 0165). It belongs to this person alone, so the export holds
 * the documents and an erasure deletes every row. The rows answer to the owner that the person-data job binds, also
 * those of a workspace that the person left.
 *
 * <p>The stores are live: a version captured between the preview and the erasure goes too. They run before the stores
 * of reviews and results, so a review that still runs finds its version gone and writes no further result.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({"captured_version", "captured_work"})
public class CapturedWorkPersonDataCatalog implements PersonDataCatalog.WorkStores {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final WorkspaceLocks workspaces;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new Held(
                        "captured_version",
                        "id,workspace_id,work_id,sequence_number,title,content,content_sha256,captured_at,expires_at",
                        -230),
                new Held("captured_work", "id,workspace_id,kind,source_key,created_at", -229));
    }

    private final class Held extends LiveJdbcPersonDataStore implements HoldsWorkspaceRows {
        Held(String table, String columns, int order) {
            super(jdbc, mapper, table, table, "t.account_id=:account", columns, "id,workspace_id", "", order);
        }

        @Override
        public void holdWorkspaceRows(PersonDataSelection selection, PersonScope frozenScope) {
            workspaces.holdForErasure(jdbc.query(
                    "SELECT DISTINCT workspace_id FROM captured_work WHERE account_id=:account",
                    JdbcPersonDataStore.parameters(frozenScope, mapper),
                    (rs, row) -> rs.getLong(1)));
        }

        /** Locks the works and then their versions, each in id order, as a capture and a sweep take them. */
        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            var person = JdbcPersonDataStore.parameters(frozenScope, mapper);
            holdWorkspaceRows(selection, frozenScope);
            jdbc.queryForList(
                    "SELECT id FROM captured_work WHERE account_id=:account ORDER BY id FOR UPDATE",
                    person,
                    Long.class);
            jdbc.queryForList(
                    "SELECT id FROM captured_version WHERE account_id=:account ORDER BY id FOR UPDATE",
                    person,
                    UUID.class);
            return super.erase(selection, frozenScope);
        }
    }
}
