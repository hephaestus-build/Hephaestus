package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.practices.contract.PresentPractice;
import de.tum.cit.aet.hephaestus.practices.contract.VersionFacts;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Practices as the contract answers them, for the tests of its readers. */
public final class PracticeContractFixtures {
    private PracticeContractFixtures() {}

    public static VersionFacts version(long id, int number, String title, @Nullable String about) {
        return new VersionFacts(
                id,
                5,
                "focused-tests",
                number,
                title,
                "v6:" + Integer.toString(number).repeat(64).substring(0, 64),
                about,
                title + " matters.",
                title + " looks good.",
                Map.of());
    }

    public static PresentPractice practice(VersionFacts current) {
        return practice(current, true, null);
    }

    public static PresentPractice practice(VersionFacts current, boolean inUse, @Nullable String feedbackMode) {
        return new PresentPractice(
                current.practiceId(),
                current.practiceSlug(),
                0,
                null,
                inUse,
                inUse ? "ACTIVE" : "DRAFT",
                feedbackMode,
                null,
                current);
    }
}
