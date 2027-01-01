package de.tum.cit.aet.hephaestus.ai.runtime;

import de.tum.cit.aet.hephaestus.context.evidence.SourceContractVersion;
import org.springframework.modulith.NamedInterface;

/** Manifest and contract versions for case evidence. */
@NamedInterface(name = "sandbox", propagate = false)
public final class SandboxLayout {

    private SandboxLayout() {}

    public static final int PRACTICE_CONTRACT_VERSION = 3;
    public static final String SOURCE_CONTRACT_VERSION = SourceContractVersion.VERSION;

    public static final String MANIFEST_PATH = "INDEX.json";
}
