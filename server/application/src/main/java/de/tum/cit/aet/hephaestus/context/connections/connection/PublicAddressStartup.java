package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.InstallationJob;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Ties a database without a public address and without a recorded webhook to the server that starts on it. A recorded
 * webhook shows the address instead, at its first check. Recovery holds a database without an address before the
 * ready event. The build profiles run without the schema.
 */
@Component
@ConditionalOnServerRole
@Profile("!specs & !cds-training")
@RequiredArgsConstructor
class PublicAddressStartup {
    private static final Logger log = LoggerFactory.getLogger(PublicAddressStartup.class);

    private final PublicAddressService addresses;

    @InstallationJob("The installation registers its public callback address.")
    @EventListener(ApplicationReadyEvent.class)
    public void storeAddress() {
        if (addresses.storeIfMissing()) {
            log.atInfo()
                    .addKeyValue("event.name", "instance.public_address.stored")
                    .addKeyValue("server.address", addresses.configuredAddress())
                    .log("Stored the public address of this server");
        }
    }
}
