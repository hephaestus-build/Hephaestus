package de.tum.cit.aet.hephaestus.architecture;

import java.nio.file.Path;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * A repository file that a test reads by its path from the repository root.
 *
 * <p>Gradle replays a pass of the architecture tier while the inputs of its task are unchanged. A test that read an
 * undeclared file would keep its old pass after that file changed, so this class refuses the file. The list is
 * {@code architectureFiles} in {@code build.gradle.kts}.
 */
public final class RepositoryFile {
    /** The whole module source tree is an input. */
    private static final String MODULE_SOURCES = "server/application/src/";

    /** Set only by the architecture task. Gradle never replays another tier, which may read any file. */
    private static final @Nullable String DECLARED = System.getProperty("hephaestus.test.architecture-files");

    private RepositoryFile() {}

    public static Path of(String path) {
        return of(path, DECLARED);
    }

    static Path of(String path, @Nullable String declared) {
        if (declared != null && !isInput(path, List.of(declared.split(",")))) {
            throw new IllegalArgumentException(path
                    + " is not an input of the architecture task. Add it to architectureFiles in build.gradle.kts");
        }
        return Path.of("../..").resolve(path);
    }

    private static boolean isInput(String path, List<String> declared) {
        return !path.contains("..") && (path.startsWith(MODULE_SOURCES) || declared.contains(path));
    }
}
