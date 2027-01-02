package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.IntegrationManifest;
import java.nio.file.Path;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Use the declarations in this build, including adapters that an instance can turn off. */
final class ProviderAdapters {
    private ProviderAdapters() {}

    static final Set<IntegrationKind> KINDS = ToolImplementationsTest.shipped(IntegrationManifest.class).stream()
            .map(IntegrationManifest::kind)
            .collect(Collectors.toUnmodifiableSet());
    static final Set<String> TOOLS = KINDS.stream().map(IntegrationKind::path).collect(Collectors.toUnmodifiableSet());
    static final Pattern NAME = Pattern.compile(String.join("|", TOOLS), Pattern.CASE_INSENSITIVE);

    private static final Path ROOT = Path.of(BASE_PACKAGE.replace('.', '/'));

    /** Only the first folder below an owner's integrations package can hold its adapter. */
    static String tool(Path source) {
        if (!source.startsWith(ROOT)) return "";
        Path part = ROOT.relativize(source);
        if (part.getNameCount() < 4 || !part.getName(1).toString().equals("integrations")) return "";
        var tool = part.getName(2).toString();
        return TOOLS.contains(tool) ? tool : "";
    }
}
