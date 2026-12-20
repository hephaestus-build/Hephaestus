package de.tum.cit.aet.hephaestus.agentruns.run;

import org.springframework.modulith.NamedInterface;

/** Where a run executes. Its holder stays the same across claims. */
@NamedInterface(name = "runs", propagate = false)
public enum AgentRunHolder {
    SANDBOX,
    SERVER
}
