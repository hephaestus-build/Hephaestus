package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * The ten modules that the server moves to, and the module that each of today's packages and classes belongs to. The
 * packages move last, so {@code target-modules.tsv} names the module of a package until its name does.
 *
 * @param order the modules from low to high. A module may use the modules before it
 * @param closed the modules that others use only through a contract
 * @param tablesClosed the modules whose tables no other module reads anew: each closed one, and those that close their
 *     tables first
 * @param packages the module of each listed package or class, or {@link #PLATFORM}
 * @param published the classes that others use although they are no contract, such as the client of a provider
 */
record TargetModules(
        List<String> order,
        Set<String> closed,
        Set<String> tablesClosed,
        Map<String, String> packages,
        Set<String> published) {
    private static final String PUBLISHED = "published";
    /** One class. A package or a pattern would also publish what somebody adds to it later. */
    private static final Pattern CLASS_NAME = Pattern.compile("(?:[a-z][a-z0-9]*\\.)+[A-Z][A-Za-z0-9]*");

    /** Technical means that every module can use. */
    private static final String PLATFORM = "platform";

    private static final String OPEN = "open";
    private static final String CLOSED = "closed";
    private static final Set<String> STATES = Set.of(OPEN, "tables-closed", CLOSED);

    private static final Path FILE = Path.of("src/test/resources/architecture/target-modules.tsv");

    static TargetModules read() {
        try {
            return parse(Files.readAllLines(FILE));
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    static TargetModules parse(List<String> lines) {
        var order = new ArrayList<String>();
        var closed = new TreeSet<String>();
        var tablesClosed = new TreeSet<String>();
        var packages = new TreeMap<String, String>();
        var published = new TreeSet<String>();
        for (String line : lines) {
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] cells = line.split("\t", -1);
            if (cells.length == 3 && cells[2].equals(PUBLISHED)) {
                if (!CLASS_NAME.matcher(cells[0]).matches())
                    throw new IllegalStateException("Publish one class, not a package or a pattern: " + line);
                published.add(cells[0]);
            } else if (cells.length != 2) {
                throw new IllegalStateException("Write a name, a tab and a value: " + line);
            }
            if (STATES.contains(cells[1])) {
                order.add(cells[0]);
                if (cells[1].equals(CLOSED)) closed.add(cells[0]);
                if (!cells[1].equals(OPEN)) tablesClosed.add(cells[0]);
            } else if (!order.contains(cells[1]) && !cells[1].equals(PLATFORM)) {
                throw new IllegalStateException("No such module: " + line);
            } else if (packages.put(cells[0], cells[1]) != null) {
                throw new IllegalStateException("Two lines for " + cells[0]);
            }
        }
        return new TargetModules(order, closed, tablesClosed, packages, published);
    }

    /** The line that decides for a top-level class: its own, or the one of the nearest package around it. */
    Optional<String> lineOf(String type) {
        if (!type.startsWith(BASE_PACKAGE + ".")) return Optional.empty();
        String name = type.substring(BASE_PACKAGE.length() + 1);
        while (!packages.containsKey(name)) {
            int dot = name.lastIndexOf('.');
            if (dot < 0) return Optional.empty();
            name = name.substring(0, dot);
        }
        return Optional.of(name);
    }

    /** The declared owner, including the platform. A package without a declaration has no owner. */
    Optional<String> ownerOf(String type) {
        return lineOf(type).map(packages::get);
    }

    /** One of the ten modules, or empty for the platform and for code that belongs to no module. */
    Optional<String> moduleOf(String type) {
        return ownerOf(type).filter(order::contains);
    }

    /** Whether a top-level class has a line of its own that publishes it. */
    boolean isPublished(String type) {
        return lineOf(type).filter(published::contains).isPresent();
    }

    /** The classes that start the server belong to no module. */
    static boolean belongsToNoModule(String type) {
        return type.indexOf('.', BASE_PACKAGE.length() + 1) < 0;
    }

    boolean isBelow(String lower, String higher) {
        return order.indexOf(lower) < order.indexOf(higher);
    }
}
