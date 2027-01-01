package de.tum.cit.aet.hephaestus.accounts.clients.spi;

import de.tum.cit.aet.hephaestus.accounts.clients.spi.AppRegistrations.AppConnectionDTO;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public interface AppConnections {
    List<AppConnectionDTO> activeForApp(UUID app, @Nullable Long workspace);

    long instanceAppCount(UUID app);
}
