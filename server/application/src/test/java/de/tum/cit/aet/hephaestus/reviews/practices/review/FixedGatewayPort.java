package de.tum.cit.aet.hephaestus.reviews.practices.review;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.concurrent.ThreadLocalRandom;

/**
 * A fixed sandbox gateway port for a test context, for the Kubernetes sandbox runtime, which cannot take port 0.
 *
 * <p>The port is free when it is picked, and the gateway binds it only when the context starts. In between, the
 * operating system can hand it out: as the port of a listener on port 0 (each cached context's server, management
 * and mock servers), as the source port of an outbound connection, or as a Docker-published port. All of those come
 * from the ephemeral range: 32768–60999 on Linux and 49152–65535 on macOS. {@code
 * TestSocketUtils.findAvailableTcpPort()} picks from 1024–65535, so its port can be lost before the bind. A port
 * below 32768 is never handed out that way.
 */
public final class FixedGatewayPort {

    private static final int LOWEST = 10_000;
    private static final int HIGHEST = 32_767;
    private static final int ATTEMPTS = 1_000;

    private FixedGatewayPort() {}

    public static int pick() {
        var random = ThreadLocalRandom.current();
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            int port = random.nextInt(LOWEST, HIGHEST + 1);
            if (isFree(port)) return port;
        }
        throw new IllegalStateException(
                "No free port in " + LOWEST + "–" + HIGHEST + " after " + ATTEMPTS + " attempts");
    }

    private static boolean isFree(int port) {
        try (var socket = new ServerSocket()) {
            socket.setReuseAddress(false);
            socket.bind(new InetSocketAddress(port));
            return true;
        } catch (IOException taken) {
            return false;
        }
    }
}
