package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** The same direct edges govern Java, SQL and the web application. */
record ServerParts(Map<String, Set<String>> edges, Map<String, Set<String>> allowed) {
    /** A top-level class, or the table of a trigger or a foreign key, that uses another class or table. */
    record Use(String user, String used) implements Comparable<Use> {
        @Override
        public int compareTo(Use other) {
            return (user + " " + used).compareTo(other.user + " " + other.used);
        }
    }

    /** Values in TableOwners can name the module, a package, or the class that maps a table. */
    Optional<String> ownerOf(String type) {
        if (!type.startsWith(BASE_PACKAGE + ".")) return Optional.empty();
        String module = type.substring(BASE_PACKAGE.length() + 1).split("\\.", 2)[0];
        return Optional.of(module).filter(allowed::containsKey);
    }

    /** Platform has a separate rule for its stores and the tables it may reach. */
    Optional<String> moduleOf(String type) {
        return ownerOf(type).filter(owner -> !owner.equals("platform"));
    }

    boolean isBelow(String lower, String higher) {
        return allowed.getOrDefault(higher, Set.of()).contains(lower);
    }

    static ServerParts read() throws IOException {
        return parse(Files.readAllLines(Path.of("../../architecture/modules.tsv")));
    }

    static ServerParts parse(List<String> lines) {
        var edges = new HashMap<String, Set<String>>();
        var modules = new HashMap<String, Set<String>>();
        for (String line : lines) {
            var row = line.split("\t", -1);
            if (row.length != 3 || row[2].isBlank()) throw new IllegalStateException(line);
            String path = row[0];
            var names = row[1].equals("-") ? List.<String>of() : List.of(row[1].split(" ", -1));
            var uses = Set.copyOf(names);
            if (names.size() != uses.size()) throw new IllegalStateException(line);
            if (!edges.keySet().containsAll(uses) || edges.containsKey(path)) throw new IllegalStateException(line);
            if (path.matches("[a-z][a-z0-9]*")) {
                if (!modules.keySet().containsAll(uses)) throw new IllegalStateException(line);
                modules.put(path, uses);
            } else if (path.matches("areas/[a-z]+/[a-z]+|domain/[a-z]+")) {
                if (uses.size() != 1 || !modules.keySet().containsAll(uses)) throw new IllegalStateException(line);
            } else {
                if (!path.matches("[a-z]+/(?:[a-z]+|[A-Z][A-Za-z0-9]*\\.java)|context/integrations/[a-z]+"))
                    throw new IllegalStateException(line);
                String parent = path.substring(0, path.lastIndexOf('/'));
                if (!uses.contains(parent)
                        || uses.stream().anyMatch(use -> !use.equals(parent) && !use.startsWith(parent + "/")))
                    throw new IllegalStateException(line);
            }
            edges.put(path, uses);
        }
        if (modules.isEmpty()) throw new IllegalStateException("Missing modules");
        return new ServerParts(edges, modules);
    }

    Set<String> misplaced() throws IOException {
        var root = Path.of("src/main/java", BASE_PACKAGE.replace('.', '/'));
        try (var files = Files.walk(root)) {
            return misplaced(
                    files.filter(Files::isRegularFile).map(root::relativize).toList());
        }
    }

    Set<String> misplaced(List<Path> files) {
        var misplaced = new HashSet<String>();
        var missing = new HashSet<>(edges.keySet());
        missing.removeIf(key -> !key.endsWith(".java"));
        for (Path path : files) {
            if (path.getNameCount() < 2 || !path.toString().endsWith(".java")) continue;
            var module = path.getName(0).toString();
            var part = path.getName(1).toString();
            if (path.getNameCount() == 2) {
                if (part.equals("package-info.java") || missing.remove(module + "/" + part)) continue;
                throw new IllegalStateException("Class at module root: " + path);
            }
            if (!allowed.containsKey(module)) throw new IllegalStateException("Unknown module: " + path);
            for (int i = 1; i < path.getNameCount() - 1; i++) {
                if (Set.of("util", "utils", "hooks", "lib", "admin")
                        .contains(path.getName(i).toString()))
                    throw new IllegalStateException("Folder by implementation type: " + path);
            }
            if (module.equals("context")
                    && part.equals("integrations")
                    && path.getNameCount() > 3
                    && !edges.containsKey("context/integrations/" + path.getName(2)))
                throw new IllegalStateException("Unknown tool: " + path);
            if (!edges.containsKey(module + "/" + part)) misplaced.add("folder " + module + "/" + part);
        }
        if (!missing.isEmpty()) throw new IllegalStateException("Remove missing module entries: " + missing);
        return misplaced;
    }

    boolean refuses(Use use) {
        String prefix = BASE_PACKAGE + ".";
        if (!use.user().startsWith(prefix) || !use.used().startsWith(prefix)) return false;
        String[] user = use.user().substring(prefix.length()).split("\\.", -1);
        String[] used = use.used().substring(prefix.length()).split("\\.", -1);
        if (user.length < 2 || used.length < 2) return false;
        if (!user[0].equals(used[0]) && !isBelow(used[0], user[0])) return true;
        if (user.length == 2 && used.length >= 3 && user[0].equals(used[0]))
            return refuses(user[0], user[1] + ".java", used[1]);
        if (used.length >= 5 && used[0].equals("context") && used[1].equals("integrations")) {
            if (user.length < 5 || !user[0].equals("context") || !user[1].equals("integrations")) return true;
            if (!user[2].equals(used[2])) {
                return refuses("context/integrations", user[2], used[2]);
            }
            if (user[3].equals("declaration")) return false;
            return used[3].equals("declaration") || refuses("context", user[3], used[3]);
        }
        return user.length >= 3 && used.length >= 3 && user[0].equals(used[0]) && refuses(user[0], user[1], used[1]);
    }

    private boolean refuses(String module, String user, String used) {
        if (user.equals(used)) return false;
        return !edges.getOrDefault(module + "/" + user, Set.of()).contains(module + "/" + used);
    }

    static String line(Use use) {
        int start = BASE_PACKAGE.length() + 1;
        return use.user().substring(start) + " -> " + use.used().substring(start);
    }
}
