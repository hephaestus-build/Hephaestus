package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.RELEASED_MIGRATIONS;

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

/**
 * The ten modules that the server moves to, and the module that each of today's packages and classes belongs to. The
 * packages move last, so {@code target-modules.tsv} names the module of a package until its name does.
 *
 * @param order the modules from low to high. A module may use the modules before it
 * @param closed the modules that others use only through a contract
 * @param packages the module of each listed package or class, or {@link #PLATFORM}
 */
record TargetModules(List<String> order, Set<String> closed, Map<String, String> packages) {
    /** Technical means that every module can use. */
    private static final String PLATFORM = "platform";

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
        var packages = new TreeMap<String, String>();
        for (String line : lines) {
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] cells = line.split("\t", -1);
            if (cells.length != 2) throw new IllegalStateException("Write a name, a tab and a value: " + line);
            if (cells[1].equals("open") || cells[1].equals("closed")) {
                order.add(cells[0]);
                if (cells[1].equals("closed")) closed.add(cells[0]);
            } else if (!order.contains(cells[1]) && !cells[1].equals(PLATFORM)) {
                throw new IllegalStateException("No such module: " + line);
            } else if (packages.put(cells[0], cells[1]) != null) {
                throw new IllegalStateException("Two lines for " + cells[0]);
            }
        }
        return new TargetModules(order, closed, packages);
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

    /** One of the ten modules, or empty for the platform and for code that belongs to no module. */
    Optional<String> moduleOf(String type) {
        return lineOf(type).map(packages::get).filter(order::contains);
    }

    /** The classes that start the server and the released migrations belong to no module. */
    static boolean belongsToNoModule(String type) {
        String name = type.substring(BASE_PACKAGE.length() + 1);
        int dot = name.indexOf('.');
        return dot < 0 || RELEASED_MIGRATIONS.contains(name.substring(0, dot));
    }

    boolean isBelow(String lower, String higher) {
        return order.indexOf(lower) < order.indexOf(higher);
    }
}
