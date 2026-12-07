package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.mentor.spi.AppQuestions.Ask;
import de.tum.cit.aet.hephaestus.mentor.spi.AppQuestions.Question;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalModelAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalReadiness;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * An ask while a writer holds an authority guard. The database cases are in {@link MentorAppQuestionsIntegrationTest}.
 */
@Tag("unit")
class MentorIntakeAppQuestionsTest {
    private static final long ACCOUNT = 11;
    private static final long WORKSPACE = 21;

    private final MentorAppQuestionRepository questions = mock(MentorAppQuestionRepository.class);
    private final MentorPlaceRepository places = mock(MentorPlaceRepository.class);
    private final MentorSourceRepository rows = mock(MentorSourceRepository.class);
    private final MentorAuthorization authorization = mock(MentorAuthorization.class);
    private final PersonalModelAdmission personalModel = mock(PersonalModelAdmission.class);
    private final PersonDataWriteFence fence = mock(PersonDataWriteFence.class);
    private final MentorIntake intake = new MentorIntake(
            rows,
            fence,
            mock(OwnerScope.class),
            authorization,
            questions,
            places,
            mock(MentorAccountAppPlaces.class),
            personalModel,
            mock(MentorEffects.class),
            event -> {},
            (kind, refs) -> {});

    @Test
    void shouldAnswerBusyAndWriteNothingWhileAWriterHoldsAnAuthorityGuard() {
        when(fence.holdForAccountWrite(ACCOUNT)).thenReturn(true);
        when(personalModel.status(ACCOUNT)).thenReturn(PersonalReadiness.READY);
        when(questions.asked(anyLong(), anyString())).thenReturn(Optional.empty());
        when(places.findPersonal(ACCOUNT)).thenReturn(Optional.empty());
        when(places.findInWorkspace(ACCOUNT, WORKSPACE)).thenReturn(Optional.of(UUID.randomUUID()));
        when(authorization.captureApp(anyLong(), any(), any())).thenReturn(new MentorAuthorization.Capture.Busy());

        assertThat(intake.ask(new Question(ACCOUNT, null, UUID.randomUUID(), "Words", null, null)))
                .isEqualTo(new Ask.Busy());
        assertThat(intake.ask(new Question(ACCOUNT, WORKSPACE, UUID.randomUUID(), "Words", null, null)))
                .isEqualTo(new Ask.Busy());
        verify(questions, never()).insertPlace(any(), anyLong(), any());
        verify(rows, never()).insertAppSource(any(), anyLong(), any(), anyString(), anyString(), anyString());
        verify(rows, never()).openRequest(any());
        verify(rows, never()).insertOwner(anyLong());
    }
}
