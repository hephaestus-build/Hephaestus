package de.tum.cit.aet.hephaestus.agentruns.runtime;

import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import org.springframework.modulith.NamedInterface;

/**
 * Shared constants for the Pi sandbox workspace ABI documented at
 * {@code docs/contributor/agent/agent-workspace-abi.mdx}. Avoid duplicating these literals —
 * they are the wire contract between the server-side workspace materialiser and the in-container
 * runner.
 */
@NamedInterface(name = "sandbox", propagate = false)
public final class SandboxLayout {

    private SandboxLayout() {}

    public static final int PRACTICE_CONTRACT_VERSION = 3;
    public static final String SOURCE_CONTRACT_VERSION = ClasspathSourceCatalogRegistry.CURRENT_VERSION_VALUE;

    /** Output directory the sandbox collects after the run. */
    public static final String OUTPUT_PREFIX = "out/";

    /** Workspace-relative prefix every {@link ContentSource} must write under. */
    public static final String CONTEXT_PREFIX = "context/";

    public static final String MANIFEST_PATH = "INDEX.json";
}
