package de.tum.cit.aet.hephaestus.reviews.checks.trend;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckView;
import java.time.Instant;
import java.util.UUID;

public final class TrendChecks {
    private TrendChecks() {}

    public static CheckView clean(long itemId, String at) {
        return judged(itemId, at, CheckOutcome.MET);
    }

    public static CheckView clean(long itemId, String at, ItemKind kind) {
        return check(itemId, UUID.randomUUID(), at, kind, CheckOutcome.MET);
    }

    public static CheckView clean(long itemId, UUID reviewId, String at) {
        return judged(itemId, reviewId, at, CheckOutcome.MET);
    }

    public static CheckView judged(long itemId, String at, CheckOutcome outcome) {
        return judged(itemId, UUID.randomUUID(), at, outcome);
    }

    public static CheckView judged(long itemId, UUID reviewId, String at, CheckOutcome outcome) {
        return check(itemId, reviewId, at, new ItemKind("github.pull_request"), outcome);
    }

    public static CheckView problem(long itemId, String at) {
        return judged(itemId, at, CheckOutcome.NOT_MET);
    }

    public static CheckView problem(long itemId, UUID reviewId, String at) {
        return judged(itemId, reviewId, at, CheckOutcome.NOT_MET);
    }

    public static CheckView noVerdict(long itemId, String at) {
        return judged(itemId, at, CheckOutcome.DOES_NOT_APPLY);
    }

    public static CheckView noVerdict(long itemId, UUID reviewId, String at) {
        return judged(itemId, reviewId, at, CheckOutcome.DOES_NOT_APPLY);
    }

    private static CheckView check(long itemId, UUID reviewId, String at, ItemKind kind, CheckOutcome outcome) {
        return ReviewTestData.view(itemId, reviewId, Instant.parse(at), kind, outcome);
    }
}
