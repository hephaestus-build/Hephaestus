package de.tum.cit.aet.hephaestus.project.adapter;

import de.tum.cit.aet.hephaestus.core.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * An editor host's team grants and the pairing requests that a person approved (ADR 0166). An erasure deletes both. A
 * request lists them without the hashes of the code and the token, which are credentials.
 *
 * <p>The stores are live: a pairing request lives 5 minutes, so one approved between the preview and the request goes
 * too. They run before the project team member store, whose erasure cascades to these rows, so that they erase and
 * count the rows themselves.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({"host_grant", "host_pairing"})
public class HostGrantPersonDataCatalog implements PersonDataCatalog {

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new LiveJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "host_grant",
                        "host_grant",
                        "t.account_id = :account",
                        "id,workspace_id,team_id,host_kind,created_at,expires_at,revoked_at",
                        "id",
                        "",
                        -140),
                new LiveJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "host_pairing",
                        "host_pairing",
                        "t.approved_account_id = :account",
                        "id,host_kind,status,created_at,expires_at",
                        "id",
                        "",
                        -140));
    }
}
