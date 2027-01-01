package de.tum.cit.aet.hephaestus.connections.integrations.github.installation;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ProviderTable;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * A personal account's installation that got no workspace is the person's data alone, so erasure removes it. An
 * adopted one stays, because it stops a replayed event from creating another workspace, but erasure clears the
 * person's login and id from it, as the workspace purge does. Export lists both. The admin who decided keeps the
 * decision, without the reference to their account.
 */
@Component
@ConditionalOnServerRole
@PersonDataStores({"github_installation", "github_installation_adopted", "github_installation_decider"})
public class GitHubInstallationPersonDataCatalog
        implements PersonDataCatalog.ConnectionStores, PersonDataCatalog.ProviderStores {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public GitHubInstallationPersonDataCatalog(NamedParameterJdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    /** The person's own GitHub account's installations, matched by its exact native identity. */
    private static String ownInstallations(String status) {
        return status + " AND t.account_type = 'USER' AND EXISTS (SELECT 1 FROM ("
                + JdbcPersonDataStore.identitiesWithOrigins()
                + """
                ) i
                WHERE i.provider = 'github' AND i.origin = 'https://github.com' AND i.subject = t.account_id::text)
                """;
    }

    @Override
    public List<ProviderTable> providerTables() {
        return List.of(new ProviderTable(
                "github.installation", List.of("installation_id"), List.of("workspace_id", "account_id")));
    }

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "github_installation",
                        "github.installation",
                        ownInstallations("t.status <> 'ADOPTED'"),
                        "installation_id,account_id,account_login,account_type,status,received_at,decided_at",
                        "installation_id",
                        ""),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "github_installation_adopted",
                        "github.installation",
                        ownInstallations("t.status = 'ADOPTED'"),
                        "installation_id,account_id,account_login,account_type,status,received_at,decided_at",
                        "installation_id",
                        "account_login=NULL,account_id=NULL"),
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "github_installation_decider",
                        "github.installation",
                        "t.decided_by_account_id = :account",
                        "installation_id,status,decided_at,decided_by_account_id",
                        "installation_id",
                        "decided_by_account_id=NULL"));
    }
}
