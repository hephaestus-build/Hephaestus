package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** The current view of Delivery. The target view describes a later boundary. */
class DeliveryComponentsArchTest extends HephaestusArchitectureTest {
    private static final Path PAGE = Path.of("../../docs/contributor/delivery.mdx");
    private static final Path PICTURE = Path.of("../../docs/diagrams/delivery.hyl");
    private static final Path USES = Path.of("src/test/resources/architecture/delivery-uses.tsv");

    private record Use(String module, String type) {
        String row() {
            return "| `" + type.substring(0, type.lastIndexOf('.')) + "` | " + module + " |";
        }
    }

    @Test
    void shouldNameTheTypesUsedOutsideTheContractAndTheirPackagesOnThePage() throws IOException {
        var modules = TargetModules.read();
        var found = new HashSet<Use>();
        for (var edge : ModuleBordersArchTest.uses(classes.stream())) {
            if (!edge.used().startsWith(BASE_PACKAGE + ".delivery.")
                    || edge.used().startsWith(BASE_PACKAGE + ".delivery.contract.")
                    || !modules.moduleOf(edge.used()).orElseThrow().equals("Delivery")) continue;
            modules.moduleOf(edge.user())
                    .filter(module -> !module.equals("Delivery"))
                    .ifPresent(module -> found.add(new Use(module, edge.used().substring(BASE_PACKAGE.length() + 1))));
        }
        var listed = new HashSet<Use>();
        for (String line : Files.readAllLines(USES)) {
            if (line.startsWith("#")) continue;
            var fields = line.split("\t", -1);
            for (String type : fields[2].split(",", -1)) listed.add(new Use(fields[0], fields[1] + "." + type));
        }
        compare(found, listed);
        var rows = Files.readAllLines(PAGE).stream()
                .filter(line -> line.startsWith("| `delivery."))
                .map(line -> line.substring(0, line.lastIndexOf('|', line.length() - 2) + 1))
                .toList();
        assertThat(rows)
                .containsExactlyInAnyOrderElementsOf(
                        found.stream().map(Use::row).collect(Collectors.toSet()));
    }

    private static void compare(Set<Use> found, Set<Use> listed) {
        assertThat(found)
                .as("Check new uses of Delivery and remove unused types from delivery-uses.tsv")
                .isEqualTo(listed);
    }

    @Test
    void shouldRefuseANewUseAndAStaleEntry() {
        var use = Set.of(new Use("Work", "delivery.action.ActionExecutor"));
        assertThatThrownBy(() -> compare(use, Set.of())).isInstanceOf(AssertionError.class);
        assertThatThrownBy(() -> compare(Set.of(), use)).isInstanceOf(AssertionError.class);
    }

    @Test
    void shouldDrawThePartsAndInterfacesOfThePage() throws IOException {
        var page = Files.readString(PAGE);
        var picture = Files.readString(PICTURE);
        assertThat(page).contains("<SystemDiagram name=\"delivery\"");
        comparePicture(page, picture);
        assertThatThrownBy(() -> comparePicture(page, picture.replace("\"Messages\"", "\"Letters\"")))
                .isInstanceOf(AssertionError.class);
    }

    private static void comparePicture(String page, String picture) {
        var interfaces = page.substring(page.indexOf("| Interface |"), page.indexOf("</SystemDiagram>"));
        var parts = page.substring(page.indexOf("| Part |"));
        assertThat(labels(picture, "(?:provides|requires)")).isEqualTo(firstColumn(interfaces));
        var components = new HashSet<>(firstColumn(parts));
        components.add("Delivery");
        assertThat(labels(picture, "component")).isEqualTo(components);
    }

    private static Set<String> firstColumn(String table) {
        return table.lines()
                .skip(2)
                .takeWhile(line -> line.startsWith("| "))
                .map(line -> line.split("\\|", -1)[1].strip())
                .collect(Collectors.toSet());
    }

    private static Set<String> labels(String picture, String function) {
        return Pattern.compile(function + "\\(\"([^\"]+)\"")
                .matcher(picture)
                .results()
                .map(match -> match.group(1).replace("\\n", " "))
                .collect(Collectors.toSet());
    }
}
