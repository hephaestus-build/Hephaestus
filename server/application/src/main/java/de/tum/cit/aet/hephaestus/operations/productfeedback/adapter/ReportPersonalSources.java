package de.tum.cit.aet.hephaestus.operations.productfeedback.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.agentruns.spi.PersonalSources;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReportPersonalSources implements PersonalSources.Instance {
    private final NamedParameterJdbcTemplate jdbc;

    @Override
    public Found of(PersonScope person) {
        var account = person.accountId();
        if (account == null) return new Found(Set.of(), Set.of());
        var drafts = jdbc.query(
                "SELECT id FROM product_feedback WHERE account_id=:account",
                Map.of("account", account),
                (row, n) -> new CallSource(Objects.requireNonNull(row.getObject(1, UUID.class)), null));
        return new Found(Set.of(), Set.copyOf(drafts));
    }
}
