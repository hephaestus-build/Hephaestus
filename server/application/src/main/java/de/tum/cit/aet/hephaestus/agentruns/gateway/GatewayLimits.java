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
    static GatewayLimits of(SandboxGatewayProperties properties) {
        return new GatewayLimits(
                properties.maxRequestBytes(), properties.requestsPerMinute(), properties.sourceRequestsPerMinute());
    }
}
