package de.tum.cit.aet.hephaestus.operations.settings;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Ties a database without a public address to the server that starts on it: a new installation, or the first start on a
 * release that stores the address. In a recovery run it changes nothing: {@link RestoreBarrierEngagement} commits its
 * hold of a database without an address while the context starts, before the ready event. The build profiles run without
 * the schema.
 */
@Component
@ConditionalOnServerRole
@Profile("!specs & !cds-training")
@RequiredArgsConstructor
class PublicAddressStartup {
    private static final Logger log = LoggerFactory.getLogger(PublicAddressStartup.class);

    private final PublicAddressService addresses;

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
