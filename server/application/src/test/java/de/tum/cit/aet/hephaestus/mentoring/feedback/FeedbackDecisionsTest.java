package de.tum.cit.aet.hephaestus.mentoring.feedback;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentoring.together.Entry;
import de.tum.cit.aet.hephaestus.mentoring.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemSends;
import de.tum.cit.aet.hephaestus.mentoring.together.Picture;
import de.tum.cit.aet.hephaestus.mentoring.together.Place;
import de.tum.cit.aet.hephaestus.mentoring.together.SessionDecided;
import de.tum.cit.aet.hephaestus.mentoring.together.Sessions;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Which record of a review ends when a session decided, and that a decision in private changes nothing on the work. */
class FeedbackDecisionsTest extends BaseUnitTest {
    private static final long WS = 11;
    private static final long ITEM = 22;
    private static final long MAYA = 33;

    private final PointsOnWork points = mock(PointsOnWork.class);
    private final ItemPlans plans = mock(ItemPlans.class);
    private final ItemSends sends = mock(ItemSends.class);
    private final ReviewFeedbackRepository records = mock(ReviewFeedbackRepository.class);
    private final FeedbackDecisions decisions = new FeedbackDecisions(points, plans, sends, records);

    private final EntryKey onWork = new EntryKey(UUID.randomUUID(), "33", Place.WORK);
    private final EntryKey toMaya = new EntryKey(UUID.randomUUID(), "33", Place.PRIVATE);
    private final EntryKey toOther = new EntryKey(UUID.randomUUID(), "34", Place.PRIVATE);
    private final EntryKey planned = new EntryKey(UUID.randomUUID(), "33", Place.WORK);
    private final UUID told = UUID.randomUUID();
    private final UUID read = UUID.randomUUID();

    FeedbackDecisionsTest() {
        lenient()
                .when(plans.picture(WS, ITEM))
                .thenReturn(new Picture(
                        9,
                        "abc",
                        List.of(),
                        List.of(
                                entry(onWork, Entry.State.SAID),
                                entry(toMaya, Entry.State.SAID),
                                entry(toOther, Entry.State.SAID),
                                entry(planned, Entry.State.PLANNED)),
                        List.of()));
        lenient().when(points.reviews(anyLong(), any())).thenReturn(Set.of());
    }

    @Test
    void shouldEndTheRecordOfTheWorkOnlyWithWhatTheWorkSessionSaidThere() {
        when(points.reviews(WS, Set.of(onWork.problem()))).thenReturn(Set.of(told));
        when(records.findDecided(WS, ITEM, "WORK", null, Sessions.work(ITEM))).thenReturn(List.of(read));

        decisions.on(new SessionDecided(WS, ITEM, Sessions.work(ITEM), null));

        verify(records).write(WS, told, "WORK", null, "FEEDBACK", null, true);
        verify(records).findDecided(WS, ITEM, "WORK", null, Sessions.work(ITEM));
        verify(records).write(WS, read, "WORK", null, "SILENT", "NO_FEEDBACK", true);
        verifyNoMoreInteractions(records);
    }

    @Test
    void shouldEndOnlyTheRecordOfThePersonWhoseMentorDecided() {
        String mentor = Sessions.mentor(WS, MAYA);
        when(points.reviews(WS, Set.of(toMaya.problem()))).thenReturn(Set.of(told));
        when(records.findDecided(WS, ITEM, "PERSON", MAYA, mentor)).thenReturn(List.of(read));

        decisions.on(new SessionDecided(WS, ITEM, mentor, MAYA));

        verify(records).write(WS, told, "PERSON", MAYA, "FEEDBACK", null, true);
        verify(records).findDecided(WS, ITEM, "PERSON", MAYA, mentor);
        verify(records).write(WS, read, "PERSON", MAYA, "SILENT", "NO_FEEDBACK", true);
        verifyNoMoreInteractions(records);
    }

    @Test
    void shouldSayNothingAboutTheWorkWhileATextWaitsForItsEnd() {
        when(sends.waits(WS, ITEM)).thenReturn(true);

        decisions.on(new SessionDecided(WS, ITEM, Sessions.work(ITEM), null));

        verifyNoInteractions(records);
    }

    private static Entry entry(EntryKey key, Entry.State state) {
        return new Entry(key, state, null, null, false, false, false, false, null, null);
    }
}
