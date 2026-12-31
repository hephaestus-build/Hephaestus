package de.tum.cit.aet.hephaestus.mentoring.adapter.privacy;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipWorkspaces;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RunningActions;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackCopyCleanupCustody;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackCopyLocations;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackResultErasure;
import de.tum.cit.aet.hephaestus.mentoring.together.ErasedPlanWords;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardReviewRequesters;
import de.tum.cit.aet.hephaestus.reviews.spi.MigratedProofText;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.spi.RecordedScmWork;
import java.sql.ResultSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * The result step of a person's erasure holds the context fence of every workspace that it erases in, before it locks
 * the first result. Only then does it read the feedback that copied the person, so feedback that commits while the
 * step waits is in the read. That read can name one more workspace, whose fence the step takes before the delete.
 */
@Tag("unit")
class ResultStepLockOrderTest {
    private static final long RESULTS = 5L;
    private static final long COPIES = 9L;
    private static final long LATE = 11L;

    @Test
    void shouldHoldEveryContextFenceBeforeTheResultsAndReadTheFeedbackAfterThem() throws Exception {
        var jdbc = mock(NamedParameterJdbcTemplate.class);
        var context = mock(ConversationContextLocks.class);
        var lateFeedback = mock(FeedbackResultErasure.class);
        var planWords = mock(ErasedPlanWords.class);
        var step = new PracticesPersonDataCatalog(
                        jdbc,
                        JsonMapper.builder().build(),
                        mock(FeedbackCopyCleanupCustody.class),
                        mock(FeedbackCopyLocations.class),
                        new PersonBindings(
                                mock(PersonIdentityResolver.class),
                                mock(AccountMembershipWorkspaces.class),
                                mock(ItemIndexService.class),
                                List.of(),
                                mock(BoardReviewRequesters.class),
                                mock(RecordedScmWork.class)),
                        lateFeedback,
                        mock(MigratedProofText.class),
                        mock(RunningActions.class),
                        new StaticListableBeanFactory().getBeanProvider(SlackReplyDeletion.class),
                        context,
                        mock(OwnerScope.class),
                        planWords)
                .contributors().stream()
                        .filter(store -> store.store().equals("result"))
                        .findFirst()
                        .orElseThrow();
        // Feedback in another workspace copied the person; it cites none of the person's results.
        when(jdbc.queryForList(contains("DISTINCT f.workspace_id"), anyMap(), eq(Long.class)))
                .thenReturn(List.of(COPIES));
        // Feedback in a further workspace copied the person while the step waited for the fences.
        var lateCopy = UUID.randomUUID();
        var row = mock(ResultSet.class);
        when(row.getLong(1)).thenReturn(LATE);
        when(row.getObject(2, UUID.class)).thenReturn(lateCopy);
        doAnswer(invocation -> {
                    invocation.<RowCallbackHandler>getArgument(2).processRow(row);
                    return null;
                })
                .when(jdbc)
                .query(contains("SELECT f.workspace_id,f.id"), anyMap(), any(RowCallbackHandler.class));
        var problem = UUID.randomUUID();
        var sighted = mock(ResultSet.class);
        when(sighted.getLong(1)).thenReturn(41L);
        when(sighted.getObject(2, UUID.class)).thenReturn(problem);
        doAnswer(invocation -> {
                    invocation.<RowCallbackHandler>getArgument(2).processRow(sighted);
                    return null;
                })
                .when(jdbc)
                .query(contains("SELECT p.item_id,p.id FROM problem"), anyMap(), any(RowCallbackHandler.class));
        var result = UUID.randomUUID();
        var selection = new PersonDataSelection(List.of(new PersonDataSelection.RowKey(
                Map.of("id", result.toString(), "workspace_id", Long.toString(RESULTS)))));

        step.erase(selection, new PersonScope(3L, List.of(), List.of()));

        var order = inOrder(jdbc, context, lateFeedback, planWords);
        order.verify(jdbc).queryForList(contains("DISTINCT f.workspace_id"), anyMap(), eq(Long.class));
        order.verify(context).exclude(eq(Set.of(RESULTS, COPIES)));
        order.verify(lateFeedback).lockResults(eq(RESULTS), anyCollection());
        // Its own transaction ends before this step locks feedback, placements or actions.
        order.verify(planWords).forgetFirst(RESULTS, Set.of(41L), Set.of(problem));
        order.verify(jdbc).query(contains("SELECT f.workspace_id,f.id"), anyMap(), any(RowCallbackHandler.class));
        order.verify(context).exclude(eq(Set.of(RESULTS, COPIES, LATE)));
        order.verify(lateFeedback).delete(eq(RESULTS), anyCollection(), anyCollection());
        order.verify(lateFeedback).delete(eq(LATE), eq(Set.of()), eq(Set.of(lateCopy)));
        order.verify(lateFeedback).keepReplaced(eq(RESULTS), anyCollection());
    }
}
