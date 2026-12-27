package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalReadiness;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorEvidenceBasis;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.RouteAdmission;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** A personal conversation requires an AI choice. The review runner serves teams only. */
@Tag("unit")
class MentorRequestKindsWithoutAChoiceTest {
    private static final long ACCOUNT = 7L;
    private static final UUID REQUEST = UUID.fromString("5b7e8a52-3a0f-4b1e-a7bb-6f2c1d9e0c33");

    private final MentorRequest request = mock(MentorRequest.class);

    @Test
    void shouldAskForAChoiceBeforeAPersonalMessage() {
        when(request.getId()).thenReturn(REQUEST);
        when(request.getAccountId()).thenReturn(ACCOUNT);
        when(request.owner()).thenReturn(new ReviewScope.Personal(ACCOUNT));
        assertThat(message().admit(request, mock(MentorAttempt.class)))
                .isEqualTo(new RouteAdmission.Refused("CHOOSE_AI"));
    }

    private static MessageKindRules message() {
        var personal = mock(PersonalModelAdmission.class);
        when(personal.admit(ACCOUNT)).thenReturn(new PersonalAdmission.Refused(PersonalReadiness.CHOOSE_AI));
        return new MessageKindRules(
                mock(MentorAuthorization.class),
                provided(mock(MentorEvidenceBasis.class)),
                provided(personal),
                mock(PersonalTurnCommitments.class),
                mock(MentorEffects.class));
    }

    private static <T> ObjectProvider<T> provided(T bean) {
        return new ObjectProvider<>() {
            @Override
            public T getObject() {
                return bean;
            }

            @Override
            public Stream<T> stream() {
                return Stream.of(bean);
            }
        };
    }
}
