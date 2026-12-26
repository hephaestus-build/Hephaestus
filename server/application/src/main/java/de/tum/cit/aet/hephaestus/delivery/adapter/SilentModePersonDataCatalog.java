package de.tum.cit.aet.hephaestus.delivery.adapter;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountErasureContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * An erasure removes the admin of the last change and the reason that they wrote. The state and its time stay. All
 * admins share one row, so the store reads and clears it only while it names the person.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({"silent_mode"})
public class SilentModePersonDataCatalog implements PersonDataCatalog, AccountErasureContributor {
    private static final String CHANGED_BY_PERSON = "t.changed_by_account_id = :account";
    private static final String REDACTION = "changed_by_account_id=NULL,reason=NULL";

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(new LiveJdbcPersonDataStore(
                jdbc,
                mapper,
                "silent_mode",
                "silent_mode",
                CHANGED_BY_PERSON,
                "id,engaged,reason,changed_at,changed_by_account_id",
                "id",
                REDACTION,
                800));
    }

    @Override
    public void eraseAccount(long accountId) {
        jdbc.update(
                "UPDATE silent_mode t SET " + REDACTION + " WHERE " + CHANGED_BY_PERSON, Map.of("account", accountId));
    }
}
