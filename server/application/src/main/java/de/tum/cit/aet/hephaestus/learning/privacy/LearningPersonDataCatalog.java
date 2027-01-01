package de.tum.cit.aet.hephaestus.learning.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** The versions that the person started or last saved. An erasure clears the person, and the text stays. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores("learning_entry_version")
@ErasesColumns({"learning_entry_version.created_by_id", "learning_entry_version.updated_by_id"})
public class LearningPersonDataCatalog implements PersonDataCatalog {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;

    @Override
    public List<PersonDataContributor> contributors() {
        // Two people can have worked on one version, so the export names neither of them.
        return List.of(
                new LiveJdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "learning_entry_version",
                        "learning_entry_version",
                        ":account IN (t.created_by_id,t.updated_by_id)",
                        "id,workspace_id,learning_entry_id,number,name,created_at,updated_at,published_at",
                        "id,workspace_id",
                        "") {
                    // Clearing the person removes the row from the account's SELECT policy.
                    @Override
                    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                        var account = frozenScope.accountId();
                        if (account == null) return 0;
                        return Objects.requireNonNull(LearningPersonDataCatalog.this.jdbc.queryForObject(
                                "SELECT public.erase_person_learning_versions() WHERE public.current_owner_account()=:account",
                                Map.of("account", account),
                                Long.class));
                    }
                });
    }
}
