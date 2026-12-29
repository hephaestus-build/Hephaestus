package de.tum.cit.aet.hephaestus.work.workspace.adapter;

import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.workspaces.spi.OrganizationFilter;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Reads the organizations from {@code hephaestus.sync.filters}. */
@Component
public class ConfiguredOrganizationFilter implements OrganizationFilter {
    private static final Logger log = LoggerFactory.getLogger(ConfiguredOrganizationFilter.class);

    private final Set<String> allowed;

    public ConfiguredOrganizationFilter(SyncSchedulerProperties properties) {
        allowed = properties.filters().allowedOrganizations().stream()
                .map(ConfiguredOrganizationFilter::normalize)
                .filter(login -> !login.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
        log.info("Initialized organization filter: allowedOrganizations={}", allowed);
    }

    @Override
    public boolean allows(@Nullable String login) {
        return allowed.isEmpty() || (login != null && allowed.contains(normalize(login)));
    }

    @Override
    public boolean isSet() {
        return !allowed.isEmpty();
    }

    private static String normalize(String login) {
        return login.trim().toLowerCase(Locale.ENGLISH);
    }
}
