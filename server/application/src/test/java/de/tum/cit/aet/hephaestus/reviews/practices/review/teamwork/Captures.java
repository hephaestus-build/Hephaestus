package de.tum.cit.aet.hephaestus.reviews.practices.review.teamwork;

import de.tum.cit.aet.hephaestus.integration.apollon.adapter.ApollonModelIndexer;
import de.tum.cit.aet.hephaestus.integration.figma.adapter.FigmaSelectionIndexer;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SnapshotIndexer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.core.io.ClassPathResource;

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
        /** The one kind that the capture's tool writes. */
        ItemKind kind() {
            return indexer.kinds().iterator().next();
        }

        /** The label of the element in version 1. */
        String label(Cited place) {
            return indexer.index(version1.getBytes(StandardCharsets.UTF_8)).elements().stream()
                    .filter(element -> element.id().equals(place.elementId()))
                    .findFirst()
                    .orElseThrow()
                    .label();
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
