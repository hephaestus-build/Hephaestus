package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.PracticePageFeedbackRouter;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.testconfig.SpiedClock;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.registry.RegisteredItemLabels;
import java.time.Clock;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** The commands that need the composer's new words refuse until MB-5006 and write nothing (CARD-COMMANDS § 6). */
class CardCommandNotYetAvailableIntegrationTest extends AbstractCardCommandIntegrationTest {

    // The mocks of CardOfReplacedFeedbackIntegrationTest, so that both share one reviewed context.
    @MockitoBean
    CurrentDeveloperLookup currentDeveloper;

    @MockitoBean
    RegisteredItemLabels itemLabels;

    @MockitoBean
    ResultVisibilityPolicy resultVisibility;

    @MockitoBean
    PracticePageFeedbackRouter pageRouter;

    @TestBean(methodName = SpiedClock.SYSTEM_TIME)
    Clock clock;

    @MockitoSpyBean
    HistoryCustodyQuery historyCustody;

    /**
     * Evidence authorization has its own tests. The fixture's result has no capture custody, so the real policy admits
     * none of it: here the page shows the evidence of the card, which is then a full card with its stated problems.
     */
    @BeforeEach
    void readAsThePerson() {
        when(currentDeveloper.currentDeveloperId()).thenReturn(Optional.of(developerId));
        when(currentDeveloper.currentDeveloperIdElseThrow()).thenReturn(developerId);
        when(resultVisibility.asOneRead(anyLong(), any()))
                .thenAnswer(call -> call.<Supplier<?>>getArgument(1).get());
        when(resultVisibility.permitsShown(anyLong(), anyCollection(), any(SourceUsePurpose.class)))
                .thenAnswer(call -> call.<Collection<ResultFacts>>getArgument(1).stream()
                        .map(ResultFacts::id)
                        .collect(Collectors.toSet()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"REQUEST_NEW_COPY", "EXCLUDE_PROBLEM", "INCLUDE_PROBLEM"})
    void shouldRefuseACommandThatIsNotYetAvailableAndWriteNothing(String command) {
        var page = posted();
        bind(feedback.findById(page).orElseThrow(), supportingResult);
        var card = card(page);
        var problems = card.path("problems");
        assertThat(problems.isEmpty()).isFalse();
        UUID problemId = command.equals("REQUEST_NEW_COPY")
                ? null
                : UUID.fromString(problems.get(0).path("problemId").asString());
        long writes = writes();

        assertThat(rejected(send(page, UUID.randomUUID(), card.path("revision").asString(), command, problemId)))
                .isEqualTo("card-command.rejected.not-yet-available");

        assertThat(writes()).isEqualTo(writes);
        assertThat(card(page).path("revision")).isEqualTo(card.path("revision"));
    }
}
