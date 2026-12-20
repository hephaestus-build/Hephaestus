package de.tum.cit.aet.hephaestus.work.scm.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.HoldsWorkspaceRows;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * The connections of workspaces installed on the person's own provider account. Their login is the namespace of the
 * workspace's repositories, like a repository's {@code owner/name}, so it stays while the workspace exists. Erasure
 * removes it from a purged workspace ({@link ErasedNamespaces}): at once when the workspace is already purged, and at
 * its purge otherwise. A row key names the connection and its workspace, so a connection deleted before the step still
 * names the workspace to erase.
 */
final class InstallationAccountPersonDataStore extends JdbcPersonDataStore implements HoldsWorkspaceRows {
    private final ErasedNamespaces namespaces;

    InstallationAccountPersonDataStore(
            NamedParameterJdbcTemplate jdbc, ObjectMapper mapper, ErasedNamespaces namespaces) {
        super(
                jdbc,
                mapper,
                "installation_account",
                "connection",
                """
                t.kind IN ('GITHUB','GITLAB') AND EXISTS (SELECT 1 FROM workspace w
                    JOIN identity_provider p ON p.type=t.kind AND p.server_url=t.config->>'serverUrl'
                    JOIN "user" u ON u.provider_id=p.id
                    WHERE w.id=t.workspace_id AND w.account_type='USER' AND u.id=ANY(:users)
                      AND lower(u.login)=lower(w.account_login))
                """,
                "id,workspace_id,kind,display_name",
                "id,workspace_id",
                "",
                195);
        this.namespaces = namespaces;
    }

    /**
     * Erases the namespace of each selected workspace that is purged, and leaves the others to their purge. The upgrade
     * named the workspace in every unfinished request's keys whose connection still existed, so a key without it names
     * a connection that is gone, and nothing is left to erase through it.
     */
    @Override
    public void holdWorkspaceRows(PersonDataSelection selection, PersonScope frozenScope) {
        namespaces.holdWorkspaces(byWorkspace(selection).keySet());
    }

    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        return namespaces.eraseSelected(byWorkspace(selection));
    }

    private static SortedMap<Long, List<Long>> byWorkspace(PersonDataSelection selection) {
        SortedMap<Long, List<Long>> byWorkspace = new TreeMap<>();
        for (var row : selection.rows()) {
            String workspace = row.columns().get("workspace_id");
            if (workspace == null) continue;
            byWorkspace
                    .computeIfAbsent(Long.valueOf(workspace), id -> new ArrayList<>())
                    .add(Long.valueOf(Objects.requireNonNull(row.columns().get("id"))));
        }
        return byWorkspace;
    }
}
