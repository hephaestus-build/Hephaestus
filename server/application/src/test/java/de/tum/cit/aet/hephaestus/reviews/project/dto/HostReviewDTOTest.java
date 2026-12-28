package de.tum.cit.aet.hephaestus.reviews.project.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.reviews.project.dto.HostReviewDTO.HostObservationCitationDTO;
import de.tum.cit.aet.hephaestus.reviews.project.dto.HostReviewDTO.HostReviewObservationDTO;
import de.tum.cit.aet.hephaestus.reviews.project.dto.HostReviewDTO.HostReviewProblemDTO;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedSnapshots.ElementRef;
import de.tum.cit.aet.hephaestus.work.spi.TeamReviewObservations;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@Tag("unit")
class HostReviewDTOTest {

    private static final UUID REVIEW = UUID.randomUUID();
    private static final UUID TEAM = UUID.randomUUID();
    private static final UUID VERSION = UUID.randomUUID();
    private static final long ITEM = 41L;
    private static final UUID SNAPSHOT = UUID.randomUUID();
    private static final Instant RECORDED = Instant.parse("2026-12-01T10:00:00Z");

    /** A host shows the server's text, so every name that the port can send needs one. */
    @Test
    void shouldHaveATextForEveryStatusOutcomeAndSeverityThatTheReviewReadCanSend() {
        Map<String, Set<String>> groups = Map.of(
                "status", TeamReviewObservations.STATUSES,
                "no-observations", TeamReviewObservations.STATUSES,
                "outcome", TeamReviewObservations.OUTCOMES,
                "severity", TeamReviewObservations.SEVERITIES);

        groups.forEach((group, names) -> names.forEach(
                name -> assertThat(HostReviewDTO.text(group, name)).isNotBlank()));
        assertThat(HostReviewDTO.text("status", "COMPLETE")).isEqualTo("Review complete");
        assertThat(HostReviewDTO.text("outcome", "NOT_MET")).isEqualTo("Not met");
        assertThat(HostReviewDTO.text("severity", "MAJOR")).isEqualTo("Major");
    }

    @Test
    void shouldPublishExactlyTheNamesTheReviewPortSupplies() {
        assertThat(HostReviewDTO.Outcome.values())
                .extracting(Enum::name)
                .containsExactlyInAnyOrderElementsOf(TeamReviewObservations.OUTCOMES);
        assertThat(HostReviewDTO.Severity.values())
                .extracting(Enum::name)
                .containsExactlyInAnyOrderElementsOf(TeamReviewObservations.SEVERITIES);
    }

    @ParameterizedTest
    @CsvSource({"UNKNOWN,MAJOR,outcome", "NOT_MET,UNKNOWN,severity"})
    void shouldRefuseAnUnknownNameBeforeLookingUpItsText(String outcome, String severity, String field) {
        var observation = new TeamReviewObservations.Observation(
                UUID.randomUUID(),
                "cup-return",
                "Cup return",
                outcome,
                null,
                RECORDED,
                List.of(new TeamReviewObservations.Problem(UUID.randomUUID(), severity, null)),
                List.of(),
                null);

        assertThatThrownBy(() -> HostReviewObservationDTO.from(observation, Map.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(field)
                .hasMessageContaining("UNKNOWN");
    }

    @Test
    void shouldNameEachCitedElementByItsStoredLabelAndKeepACitationWhoseSnapshotIsGone() {
        UUID observation = UUID.randomUUID();
        UUID problem = UUID.randomUUID();
        var page = new TeamReviewObservations.Page(
                REVIEW,
                TEAM,
                ITEM,
                VERSION,
                2,
                "COMPLETE",
                true,
                List.of(new TeamReviewObservations.Observation(
                        observation,
                        "cup-return",
                        "Cup return",
                        "NOT_MET",
                        "The board names no owner.",
                        RECORDED,
                        List.of(new TeamReviewObservations.Problem(problem, "MAJOR", "No owner")),
                        List.of(
                                new TeamReviewObservations.Anchor(VERSION, SNAPSHOT, "1:2"),
                                new TeamReviewObservations.Anchor(VERSION, SNAPSHOT, "1:3"),
                                new TeamReviewObservations.Anchor(VERSION, null, "1:4")),
                        "Hidden layers were not read.")),
                null);

        var review = HostReviewDTO.from(page, Map.of(new ElementRef(SNAPSHOT, "1:2"), "Who returns the mugs"));

        assertThat(review)
                .isEqualTo(new HostReviewDTO(
                        REVIEW,
                        ITEM,
                        VERSION,
                        2,
                        "Review complete",
                        true,
                        "Only current members of your team can see this review’s observations.",
                        true,
                        null,
                        null,
                        List.of(new HostReviewObservationDTO(
                                observation,
                                "Cup return",
                                HostReviewDTO.Outcome.NOT_MET,
                                "Not met",
                                "The board names no owner.",
                                RECORDED,
                                List.of(new HostReviewProblemDTO(
                                        problem, HostReviewDTO.Severity.MAJOR, "Major", "No owner")),
                                List.of(
                                        new HostObservationCitationDTO(
                                                VERSION, SNAPSHOT, "1:2", "Who returns the mugs"),
                                        new HostObservationCitationDTO(VERSION, SNAPSHOT, "1:3", null),
                                        new HostObservationCitationDTO(VERSION, null, "1:4", null)),
                                "Hidden layers were not read."))));
    }

    /**
     * A review that shows no observation says why, by its status. None of these says that the work was checked and
     * nothing was found: a capture failure or withheld feedback is never "no observations".
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "QUEUED|false|Hephaestus is waiting to review this version."
                        + " Its observations appear here once it records them.",
                "RUNNING|false|Hephaestus is still reviewing this version."
                        + " Its observations appear here once it records them.",
                "COMPLETE|true|This review has no observations to show. That says nothing about your work.",
                "PARTIAL|true|Hephaestus did not finish this review, or it held back what it found."
                        + " That says nothing about your work.",
                "FAILED|true|This review failed before it recorded an observation. That says nothing about your work.",
                "CANCELLED|true|This review was cancelled before it recorded an observation."
                        + " That says nothing about your work."
            })
    void shouldSayWhyAReviewOfEachStatusShowsNoObservationAndWhetherItHasClosed(
            String status, boolean closed, String text) {
        var page = new TeamReviewObservations.Page(REVIEW, TEAM, ITEM, VERSION, 2, status, true, List.of(), null);

        var review = HostReviewDTO.from(page, Map.of());

        assertThat(review.observationsText()).isEqualTo(text);
        assertThat(review.closed()).isEqualTo(closed);
    }

    @Test
    void shouldSayEvidenceNoLongerAvailableOnceTheVersionHasEnded() {
        var page = new TeamReviewObservations.Page(REVIEW, TEAM, ITEM, VERSION, 2, "COMPLETE", false, List.of(), null);

        assertThat(HostReviewDTO.from(page, Map.of()))
                .isEqualTo(new HostReviewDTO(
                        REVIEW,
                        ITEM,
                        VERSION,
                        2,
                        "Review complete",
                        true,
                        "Only current members of your team can see this review’s observations.",
                        false,
                        "Evidence no longer available",
                        null,
                        List.of()));
    }
}
