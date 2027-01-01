package de.tum.cit.aet.hephaestus.accounts.account.adapter;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** The verified claim admits the owner function that moves protected rows across workspaces. */
@Component
@Order(30)
@ConditionalOnServerRole
@RequiredArgsConstructor
public class AccountRowAbsorption implements AccountAbsorptionContributor {
    private final JdbcTemplate jdbc;

    @Override
    public void absorb(long claimedAccountId, long unclaimedAccountId) {
        jdbc.queryForObject(
                "SELECT public.person_row_sweep('ACCOUNT_ABSORB', ?, ?, CAST(NULL AS timestamptz))",
                Integer.class,
                unclaimedAccountId,
                claimedAccountId);
    }
}
