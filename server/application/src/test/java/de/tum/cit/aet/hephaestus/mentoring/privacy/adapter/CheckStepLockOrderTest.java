package de.tum.cit.aet.hephaestus.mentoring.privacy.adapter;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipWorkspaces;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecordedScmWork;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.ErasedCheckLocks;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ErasedPlanWords;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackDeliveries;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SourceItems;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.BoardReviewRequesters;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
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
 * The check step of a person's erasure holds the context fence of every workspace that it erases in, before it locks
 * the first check. It clears the words that the feedback plans copied from the checks before it deletes them.
 */
@Tag("unit")
class CheckStepLockOrderTest {
    private static final long CHECKS = 5L;

    @Test
    void shouldHoldTheContextFenceBeforeTheChecksAndForgetThePlanWordsBeforeTheDelete() throws Exception {
        var jdbc = mock(NamedParameterJdbcTemplate.class);
        var context = mock(ConversationContextLocks.class);
        var checks = mock(CheckRepository.class);
        var planWords = mock(ErasedPlanWords.class);
        var step = new PracticesPersonDataCatalog(
                        jdbc,
                        JsonMapper.builder().build(),
                        new PersonBindings(
                                mock(PersonIdentityResolver.class),
                                mock(AccountMembershipWorkspaces.class),
                                mock(SourceItems.class),
                                mock(BoardReviewRequesters.class),
                                mock(RecordedScmWork.class)),
                        new ErasedCheckLocks(checks),
                        mock(SlackDeliveries.class),
                        new StaticListableBeanFactory().getBeanProvider(SlackReplyDeletion.class),
                        context,
                        mock(OwnerScope.class),
                        mock(ActorPlaces.class),
                        planWords)
                .contributors().stream()
                        .filter(store -> store.store().equals("review_check"))
                        .findFirst()
                        .orElseThrow();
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
        var check = UUID.randomUUID();
        var selection = new PersonDataSelection(List.of(
                new PersonDataSelection.RowKey(Map.of("id", check.toString(), "workspace_id", Long.toString(CHECKS)))));

        step.erase(selection, new PersonScope(3L, List.of(), List.of()));

        var order = inOrder(jdbc, context, checks, planWords);
        order.verify(context).exclude(eq(Set.of(CHECKS)));
        order.verify(checks).lockInIdOrder(CHECKS, new UUID[] {check});
        order.verify(planWords).forgetFirst(CHECKS, Set.of(41L), Set.of(problem));
        order.verify(checks).keepReplaced(CHECKS, new UUID[] {check});
        order.verify(jdbc).update(contains("DELETE FROM"), anyMap());
    }
}
