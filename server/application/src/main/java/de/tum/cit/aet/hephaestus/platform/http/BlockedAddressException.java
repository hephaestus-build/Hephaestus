package de.tum.cit.aet.hephaestus.platform.http;

import java.io.Serial;
import java.net.UnknownHostException;

/** The guard refused the address of a host, so no request went to it. It is no fault of the host. */
public final class BlockedAddressException extends UnknownHostException {
    @Serial
    private static final long serialVersionUID = 1L;

    BlockedAddressException(String message) {
        super(message);
    }
}
