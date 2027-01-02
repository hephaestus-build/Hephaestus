package de.tum.cit.aet.hephaestus.testconfig;

import java.util.List;
import java.util.stream.LongStream;

/**
 * The seeds of a test that compares the database with a model. A pull request runs the same few each time. The nightly
 * run gives more, and new ones. A failure names its seed, and {@code -Phephaestus.model.seed=<seed>} starts there.
 */
public final class ModelSeeds {
    private ModelSeeds() {}

    public static List<Long> atLeast(int sequences) {
        long first = Long.getLong("hephaestus.model.seed", 1);
        return LongStream.range(first, first + Integer.getInteger("hephaestus.model.sequences", sequences))
                .boxed()
                .toList();
    }
}
