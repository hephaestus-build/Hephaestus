package de.tum.cit.aet.hephaestus.agentruns.sandbox.claim;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** In-memory launches and releases for gateway tests. */
public interface SandboxClaims {

    /** Creates the claim; a claim of that name that exists already is no error. */
    void create(Claim claim);

    /** Deletes the claim and waits for its sandbox to be gone; a claim that is gone is no error. */
    void delete(String name);

    record Claim(String name, UUID sandboxId, AgentSandboxKind kind, Instant shutdownAt, Map<String, String> env) {
        public Claim {
            env = Map.copyOf(env);
        }

        @Override
        public String toString() {
            return "Claim[name=" + name + ", sandboxId=" + sandboxId + ", kind=" + kind + ", shutdownAt=" + shutdownAt
                    + ", env=***]";
        }
    }
}
