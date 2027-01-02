package de.tum.cit.aet.hephaestus.accounts.identities.apps;

import de.tum.cit.aet.hephaestus.accounts.identities.apps.AppRegistrations.AppConnectionDTO;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public interface AppConnections {
    record Dependents(long connections, long signIns, long linkedAccounts) {}

    Dependents dependents(UUID app);

    List<AppConnectionDTO> activeForApp(UUID app, @Nullable Long workspace);
}
