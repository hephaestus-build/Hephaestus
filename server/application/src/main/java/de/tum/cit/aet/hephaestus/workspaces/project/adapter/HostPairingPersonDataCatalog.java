package de.tum.cit.aet.hephaestus.workspaces.project.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * The pairing requests that a person approved (ADR 0166). An erasure deletes them. A request lists them without the
 * hashes of the code and the challenge, which are credentials. An editor host's session is a client session: the core
 * catalog exports and erases it, with its kind and device label.
 *
 * <p>The store is live: a pairing request lives 5 minutes, so one approved between the preview and the request goes
 * too.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores("host_pairing")
public class HostPairingPersonDataCatalog implements PersonDataCatalog {

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(new LiveJdbcPersonDataStore(
                jdbc,
                mapper,
                "host_pairing",
                "host_pairing",
                "t.approved_account_id = :account",
                "id,client_kind,device_label,status,created_at,expires_at",
                "id",
                "",
                -140));
    }
}
