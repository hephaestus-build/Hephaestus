package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionDecided;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Sessions;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Which record of a review ends when a session decided, and that a decision in private changes nothing on the work. */
class FeedbackDecisionsTest extends BaseUnitTest {
    private static final long WS = 11;
    private static final long ITEM = 22;
    private static final long MAYA = 33;

    private final ItemSends sends = mock(ItemSends.class);
    private final ReviewFeedbackRepository records = mock(ReviewFeedbackRepository.class);
    private final FeedbackDecisions decisions = new FeedbackDecisions(mock(OwnerScope.class), sends, records);

    private final UUID told = UUID.randomUUID();
    private final UUID read = UUID.randomUUID();

    @Test
    void shouldEndTheRecordOfTheWorkOnlyWithWhatTheWorkSessionSaidThere() {
        when(records.deliveredReviews(WS, ITEM, null)).thenReturn(List.of(told));
        when(records.findDecided(WS, ITEM, "WORK", null, Sessions.shared(ITEM))).thenReturn(List.of(read));

        decisions.on(new SessionDecided(WS, ITEM, Sessions.shared(ITEM), null));

        verify(records).deliveredReviews(WS, ITEM, null);
        verify(records).write(WS, told, "WORK", null, "FEEDBACK", null, true);
        verify(records).findDecided(WS, ITEM, "WORK", null, Sessions.shared(ITEM));
        verify(records).write(WS, read, "WORK", null, "SILENT", "NO_FEEDBACK", true);
        verifyNoMoreInteractions(records);
    }

    @Test
    void shouldEndOnlyTheRecordOfThePersonWhoseSessionDecided() {
        String personal = Sessions.personal(WS, MAYA);
        when(records.deliveredReviews(WS, ITEM, MAYA)).thenReturn(List.of(told));
        when(records.findDecided(WS, ITEM, "PERSON", MAYA, personal)).thenReturn(List.of(read));

        decisions.on(new SessionDecided(WS, ITEM, personal, MAYA));

        verify(records).deliveredReviews(WS, ITEM, MAYA);
        verify(records).write(WS, told, "PERSON", MAYA, "FEEDBACK", null, true);
        verify(records).findDecided(WS, ITEM, "PERSON", MAYA, personal);
        verify(records).write(WS, read, "PERSON", MAYA, "SILENT", "NO_FEEDBACK", true);
        verifyNoMoreInteractions(records);
    }

    @Test
    void shouldSayNothingAboutTheWorkWhileATextWaitsForItsEnd() {
        when(sends.waits(WS, ITEM)).thenReturn(true);

        decisions.on(new SessionDecided(WS, ITEM, Sessions.shared(ITEM), null));

        verifyNoInteractions(records);
    }
}
