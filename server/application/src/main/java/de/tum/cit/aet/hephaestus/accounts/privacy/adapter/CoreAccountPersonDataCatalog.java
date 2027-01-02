package de.tum.cit.aet.hephaestus.accounts.privacy.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.auth.AccountPurger;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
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
public class CoreAccountPersonDataCatalog implements PersonDataCatalog.AccountStores {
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
                        "id,display_name,primary_email,status,public_activity_visible,ai_choice,ai_choice_at,ai_choice_wording,ai_personal_scope_at,first_agreement_answered_at,restore_notice_dismissed_at,feedback_delivery_enabled,created_at,time_zone,passkey_protection_enabled",
                        "id",
                        "") {
                    @Override
                    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                        for (var row : selection.rows())
                            purger.purgeInCurrentTransaction(
                                    Long.valueOf(row.columns().get("id")));
                        return selection.rows().size();
                    }

                    // The step keeps the row as a tombstone. A row that is no longer one holds something again.
                    @Override
                    public PersonDataSelection left(PersonScope person) {
                        return selectAlso(
                                person,
                                "t.status<>'DELETED' OR t.display_name<>'" + AccountPurger.TOMBSTONE_DISPLAY_NAME
                                        + "' OR t.feedback_delivery_enabled OR t.public_activity_visible"
                                        + " OR t.passkey_protection_enabled OR t.passkey_recovery_required"
                                        + " OR num_nonnulls(t.primary_email, t.primary_email_verified_at, t.time_zone,"
                                        + " t.ai_choice, t.ai_choice_at, t.ai_choice_wording, t.ai_personal_scope_at,"
                                        + " t.first_agreement_answered_at, t.restore_notice_dismissed_at,"
                                        + " t.passkey_user_handle) > 0");
                    }
                });
    }
}
