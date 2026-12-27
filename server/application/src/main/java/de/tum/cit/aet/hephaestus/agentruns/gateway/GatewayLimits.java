package de.tum.cit.aet.hephaestus.agentruns.gateway;

import org.springframework.modulith.NamedInterface;

/**
 * What the sandbox gateway accepts from its callers, as the operator configured it.
 *
 * @param maxRequestBytes the largest request body in bytes
 * @param requestsPerMinute the most requests per minute of each sandbox caller
 * @param sourceRequestsPerMinute the most requests per minute of one source address
 */
@NamedInterface(name = "gateway", propagate = false)
public record GatewayLimits(int maxRequestBytes, int requestsPerMinute, int sourceRequestsPerMinute) {
    /** The largest update of a turn's partial answer, as UTF-8 JSON; its text may escape characters. */
    public static final int MAX_TURN_UPDATE_BYTES = 1024 * 1024;

    /** The largest call about a step of a review program: at most 128 KiB of output, or the paths that it rests on. */
    public static final int MAX_STEP_BYTES = 256 * 1024;

    static GatewayLimits of(SandboxGatewayProperties properties) {
        return new GatewayLimits(
                properties.maxRequestBytes(), properties.requestsPerMinute(), properties.sourceRequestsPerMinute());
    }
}
