package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import java.util.Arrays;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/** A declaration for a synthetic adapter, whose reasons nobody reads. */
public final class CapabilitiesFixture {
    private CapabilitiesFixture() {}

    public static Capabilities declaring(Set<Capability> declared) {
        return new Capabilities(
                declared,
                Arrays.stream(Capability.values())
                        .filter(Predicate.not(declared::contains))
                        .collect(Collectors.toMap(capability -> capability, capability -> "Not in this fixture.")));
    }
}
