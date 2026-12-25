package de.tum.cit.aet.hephaestus.reviews.review.teamwork;

import de.tum.cit.aet.hephaestus.work.apollon.adapter.ApollonModelIndexer;
import de.tum.cit.aet.hephaestus.work.figma.adapter.FigmaSelectionIndexer;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.SnapshotIndex;
import de.tum.cit.aet.hephaestus.work.spi.SnapshotIndexer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Synthetic captures of team work. Each observation cites two places of its version 1. The team review journey submits
 * {@link #figma()} and {@link #apollon()}, which the product's own indexers read. {@link #board()} and {@link #model()}
 * hold the indexer contract for formats that no tool writes.
 */
final class Captures {
    /**
     * One kind for both test indexers, because a practice runs on one kind. A real indexer declares the kinds of its own
     * tool.
     */
    static final ItemKind KIND = new ItemKind("team.board");

    /** A place the observation rests on: an element of version 1 and the exact line it quotes. */
    record Cited(String elementId, String quote) {}

    record Capture(String name, SnapshotIndexer indexer, String version1, String version2, List<Cited> cited) {
        /** The kind of a team's work that the capture's tool writes. */
        ItemKind kind() {
            return indexer.kinds().stream()
                    .filter(ItemKind::isTeamWork)
                    .findFirst()
                    .orElseThrow();
        }

        /** The label of the element in version 1. */
        String label(Cited place) {
            return elements(version1).stream()
                    .filter(element -> element.id().equals(place.elementId()))
                    .findFirst()
                    .orElseThrow()
                    .label();
        }

        /** The cited places whose element version 2 holds unchanged, so a review of version 2 can cite them too. */
        List<Cited> citedInBoth() {
            var after = elements(version2);
            return cited.stream()
                    .filter(place -> elements(version1).stream()
                            .filter(element -> element.id().equals(place.elementId()))
                            .anyMatch(after::contains))
                    .toList();
        }

        /**
         * The text of version 1 that version 2 no longer has, as the index cites it and as the captured document holds
         * it: what nothing may serve once version 1 is withdrawn.
         */
        List<String> removedByVersion2() {
            return Stream.concat(
                            removed(cited(version1), cited(version2)), removed(written(version1), written(version2)))
                    .distinct()
                    .toList();
        }

        private static Stream<String> removed(Set<String> before, Set<String> after) {
            return before.stream().filter(line -> !after.contains(line));
        }

        private Set<String> cited(String document) {
            return elements(document).stream()
                    .flatMap(element -> element.text().stream())
                    .collect(Collectors.toSet());
        }

        /** Each line of the document's string values that has a space: ids and kinds are not content. */
        private static Set<String> written(String document) {
            var lines = new HashSet<String>();
            strings(JsonMapper.shared().readTree(document), lines);
            lines.removeIf(line -> line.indexOf(' ') < 0);
            return lines;
        }

        private static void strings(JsonNode node, Set<String> lines) {
            if (node.isString()) lines.addAll(List.of(node.asString().split("\n")));
            for (var child : node) strings(child, lines);
        }

        private List<SnapshotIndex.Element> elements(String document) {
            return indexer.index(document.getBytes(StandardCharsets.UTF_8)).elements();
        }

        @Override
        public String toString() {
            return name;
        }
    }

    static Capture board() {
        return new Capture(
                "board",
                new BoardFixtureIndexer(),
                fixture("board-v1.json"),
                fixture("board-v2.json"),
                List.of(
                        new Cited("c-use-gains", "Gains × Use: Refunds arrive the same day"),
                        new Cited("c-use-impact", "(empty)")));
    }

    static Capture model() {
        return new Capture(
                "model",
                new ModelFixtureIndexer(),
                fixture("model-v1.json"),
                fixture("model-v2.json"),
                List.of(
                        new Cited("e-lines", "Multiplicity at Order: not written"),
                        new Cited("c-order", "Class Order")));
    }

    /** The document the Figma plugin captures in FigJam; the plugin's own test produces the same bytes. */
    static Capture figma() {
        return new Capture(
                "figma",
                new FigmaSelectionIndexer(),
                fixture("figma-v1.json"),
                fixture("figma-v2.json"),
                List.of(
                        new Cited("10:2/1/1", "Gains × Use: Refunds arrive the same day"),
                        new Cited("10:2/2/1", "Wider impact × Use: (empty)")));
    }

    static Capture apollon() {
        return new Capture(
                "apollon",
                new ApollonModelIndexer(),
                fixture("apollon-v1.json"),
                fixture("apollon-v2.json"),
                List.of(
                        new Cited("e-lines", "Source end \"OrderLine\": multiplicity \"1..*\", role not written."),
                        new Cited("c-order", "Class \"Order\"")));
    }

    private static String fixture(String name) {
        try {
            return new ClassPathResource("team-review/" + name).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Captures() {}
}
