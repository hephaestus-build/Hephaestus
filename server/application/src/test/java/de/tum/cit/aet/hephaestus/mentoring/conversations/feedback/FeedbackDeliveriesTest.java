package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.people.People;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry.ActorProfile;
import de.tum.cit.aet.hephaestus.accounts.signin.spi.WorkspaceAdminAssurance;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.Evidence;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackDeliveriesDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Entry;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Intent;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends.Saved;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Picture;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Place;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.WorkspaceAccessService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.web.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Who reads the plan of a piece of work, and who may say that an unconfirmed comment is there. */
class FeedbackDeliveriesTest extends BaseUnitTest {
    private static final long WS = 11;
    private static final long ITEM = 22;
    private static final long AUTHOR = 33;
    private static final long OTHER = 34;

    private final ItemPlans plans = mock(ItemPlans.class);
    private final ItemSends sends = mock(ItemSends.class);
    private final AuthorRemovals removals = mock(AuthorRemovals.class);
    private final FeedbackDecisions decisions = mock(FeedbackDecisions.class);
    private final Evidence evidence = mock(Evidence.class);
    private final GitProviderRegistry actors = mock(GitProviderRegistry.class);
    private final PersonIdentityResolver identities = mock(PersonIdentityResolver.class);
    private final WorkspaceAccessService access = mock(WorkspaceAccessService.class);
    private final WorkspaceAdminAssurance assurance = mock(WorkspaceAdminAssurance.class);
    private final FeedbackDeliveries page = new FeedbackDeliveries(
            plans, sends, removals, decisions, evidence, actors, identities, mock(People.class), access, assurance);

    private final EntryKey onWork = new EntryKey(UUID.randomUUID(), "33", Place.WORK);

    FeedbackDeliveriesTest() {
        lenient()
                .when(evidence.work(WS, ITEM))
                .thenReturn(
                        Optional.of(new Evidence.Work(8, "github:1#7", "https://github.com", "a/b", ITEM, 5L, null)));
        lenient()
                .when(actors.actors(any()))
                .thenReturn(
                        Map.of(5L, new ActorProfile(5, 1, "GITHUB", "https://github.com", "55", "maya", "Maya", true)));
        lenient().when(identities.accountFor(new PersonIdentity(1, "55", null))).thenReturn(Optional.of(AUTHOR));
        lenient()
                .when(plans.picture(WS, ITEM))
                .thenReturn(new Picture(
                        9,
                        "abc",
                        List.of(),
                        List.of(entry(onWork), entry(new EntryKey(UUID.randomUUID(), "33", Place.PRIVATE)))));
        lenient().when(sends.settled(WS, ITEM)).thenReturn(Map.of());
        lenient().when(sends.find(anyLong(), any())).thenReturn(Optional.empty());
        lenient()
                .when(sends.find(WS, "w1"))
                .thenReturn(Optional.of(new Saved(ITEM, Intent.Kind.TELL, List.of(onWork))));
    }

    @Test
    void shouldShowTheAuthorTheEntriesOnTheWorkAndNoPrivateOne() {
        assertThat(page.read(WS, ITEM, AUTHOR).entries())
                .extracting(FeedbackDeliveriesDTO.Entry::problemId, FeedbackDeliveriesDTO.Entry::sendKey)
                .containsExactly(tuple(onWork.problem(), "w1"));
    }

    @Test
    void shouldRefuseAMemberWhoIsNeitherAuthorNorAdmin() {
        assertThatThrownBy(() -> page.read(WS, ITEM, OTHER)).isInstanceOf(AccessForbiddenException.class);
        assertThatThrownBy(() -> page.settle(WS, ITEM, "w1", OTHER, true)).isInstanceOf(AccessForbiddenException.class);

        verify(sends, never()).settle(anyLong(), anyLong(), any(), anyLong(), anyBoolean());
    }

    @Test
    void shouldAskOnlyAnAdminForThePasskeyWhenTheySettleTheWorkOfSomebodyElse() {
        page.settle(WS, ITEM, "w1", AUTHOR, false);
        verify(assurance, never()).require(true);
        verify(sends).settle(WS, ITEM, "w1", AUTHOR, false);

        when(access.isAdminWithoutElevation()).thenReturn(true);
        page.settle(WS, ITEM, "w1", OTHER, true);
        verify(assurance).require(true);
        verify(sends).settle(WS, ITEM, "w1", OTHER, true);
    }

    @Test
    void shouldLetOnlyTheAuthorHaveACommentRemoved() {
        lenient().when(access.isAdminWithoutElevation()).thenReturn(true);
        when(removals.shown(WS, ITEM))
                .thenReturn(Map.of(onWork, new AuthorRemovals.Shown("w1", FeedbackDeliveriesDTO.Removal.AVAILABLE)));

        assertThatThrownBy(() -> page.remove(WS, ITEM, "w1", OTHER)).isInstanceOf(AccessForbiddenException.class);
        verify(removals, never()).ask(anyLong(), anyLong(), any());
        assertThat(page.read(WS, ITEM, OTHER).entries())
                .extracting(FeedbackDeliveriesDTO.Entry::commentKey, FeedbackDeliveriesDTO.Entry::removal)
                .containsExactly(tuple(null, null));

        assertThat(page.remove(WS, ITEM, "w1", AUTHOR).entries())
                .extracting(FeedbackDeliveriesDTO.Entry::commentKey, FeedbackDeliveriesDTO.Entry::removal)
                .containsExactly(tuple("w1", FeedbackDeliveriesDTO.Removal.AVAILABLE));
        verify(removals).ask(WS, ITEM, "w1");
    }

    @Test
    void shouldKnowNoCommentOfOtherWork() {
        when(sends.find(WS, "w2")).thenReturn(Optional.of(new Saved(ITEM + 1, Intent.Kind.TELL, List.of(onWork))));

        assertThatThrownBy(() -> page.settle(WS, ITEM, "w2", AUTHOR, true)).isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> page.settle(WS, ITEM, "none", AUTHOR, true))
                .isInstanceOf(EntityNotFoundException.class);
    }

    private static Entry entry(EntryKey key) {
        return new Entry(key, Entry.State.SAYING, "w1", null, false, false, true, false, null, null);
    }
}
