package de.tum.cit.aet.hephaestus.reviews.practices.adapter;

import de.tum.cit.aet.hephaestus.core.security.SecurityUtils;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.CurrentDeveloperLookup;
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
