package de.tum.cit.aet.hephaestus.accounts.auth.adapter;

import de.tum.cit.aet.hephaestus.accounts.auth.AccountPurger;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores({"account"})
class CoreAccountPersonDataCatalog implements PersonDataCatalog {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final AccountPurger purger;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(
                new JdbcPersonDataStore(
                        jdbc,
                        mapper,
                        "account",
                        "account",
                        "t.id=:account",
                        "id,display_name,primary_email,status,public_activity_visible,ai_choice,ai_choice_at,ai_personal_scope_at,ai_personal_scope_version,first_agreement_answered_at,restore_notice_dismissed_at,feedback_delivery_enabled,created_at,time_zone,passkey_protection_enabled",
                        "id",
                        "",
                        1000) {
                    @Override
                    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                        for (var row : selection.rows())
                            purger.purgeInCurrentTransaction(
                                    Long.valueOf(row.columns().get("id")));
                        return selection.rows().size();
                    }
                });
    }
}
