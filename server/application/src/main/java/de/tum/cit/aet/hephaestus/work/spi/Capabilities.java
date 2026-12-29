package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * What one adapter can do, and why it lacks the rest. Each {@link Capability} is on exactly one side, so a new
 * capability makes every adapter decide.
 *
 * @param declared what the adapter supports
 * @param missing one sentence for each other capability, in the words of {@code docs/user/integrations.mdx}
 */
public record Capabilities(Set<Capability> declared, Map<Capability, String> missing) {
    public Capabilities {
        declared = Set.copyOf(declared);
        missing = Map.copyOf(missing);
        var undecided = EnumSet.allOf(Capability.class);
        undecided.removeAll(declared);
        if (!undecided.equals(missing.keySet()))
            throw new IllegalArgumentException(
                    "Give a reason for exactly the capabilities that are not declared: " + undecided);
        if (missing.values().stream().anyMatch(String::isBlank))
            throw new IllegalArgumentException("A missing capability needs a reason");
    }
}
