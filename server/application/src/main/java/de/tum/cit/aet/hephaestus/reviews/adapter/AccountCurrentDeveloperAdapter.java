package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
public class AccountCurrentDeveloperAdapter implements CurrentDeveloperLookup {
    @Override
    public Optional<Long> currentDeveloperId() {
        return SecurityUtils.getCurrentAccountId();
    }

    @Override
    public long currentDeveloperIdElseThrow() {
        return currentDeveloperId().orElseThrow();
    }
}
