package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeFeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.contract.PresentPractice;
import de.tum.cit.aet.hephaestus.practices.contract.VersionFacts;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/** Practices as the contract answers them, for the tests of its readers. */
public final class PracticeContractFixtures {
    private PracticeContractFixtures() {}

    public static Set<Long> currentPins(Practices practices, long workspaceId, Set<Long> pins) {
        return practices.versions(workspaceId, pins).values().stream()
                .filter(version -> Objects.equals(version.meaningKey(), version.currentMeaningKey()))
                .map(VersionFacts::id)
                .collect(Collectors.toSet());
    }

    public static VersionFacts version(long id, int number, String title, @Nullable String about) {
        return new VersionFacts(
                id,
                5,
                "focused-tests",
                number,
                title,
                number,
                (long) number,
                true,
                true,
                null,
                about,
                title + " matters.",
                title + " looks good.",
                Map.of());
    }

    public static PresentPractice practice(VersionFacts current) {
        return practice(current, true, null);
    }

    public static PresentPractice practice(VersionFacts current, boolean inUse, @Nullable FeedbackMode feedbackMode) {
        return new PresentPractice(
                current.practiceId(),
                current.practiceSlug(),
                0,
                null,
                inUse,
                inUse ? "ACTIVE" : "DRAFT",
                "scm.pull_request",
                false,
                feedbackMode == null
                        ? PracticeFeedbackMode.FOLLOWS_WORKSPACE
                        : PracticeFeedbackMode.valueOf(feedbackMode.name()),
                null,
                current);
    }
}
