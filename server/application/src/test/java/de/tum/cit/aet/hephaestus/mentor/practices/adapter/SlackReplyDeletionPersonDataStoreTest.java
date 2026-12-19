package de.tum.cit.aet.hephaestus.mentor.practices.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataContributor.ExternalDelivery;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** Which replies an erasure freezes for Hephaestus to delete (#5447 C1). */
class SlackReplyDeletionPersonDataStoreTest extends BaseUnitTest {
    private static final String REPLY =
            "slack:T0TEAM/D0DM/1700000000.000100?question=0b1c2d3e-0000-4000-8000-000000000001";

    private final ExternalFeedbackPersonDataStore copies = mock(ExternalFeedbackPersonDataStore.class);
    private final PersonScope person = new PersonScope(42L, List.of(), List.of());

    @Test
    void shouldFreezeEachDeletableReplyByItsWorkspaceAndLocator() {
        var beans = new StaticListableBeanFactory();
        beans.addBean("deletion", (SlackReplyDeletion)
                (workspace, locator, admit) -> new SlackReplyDeletion.Outcome.Deleted());
        var selected = new PersonDataSelection(List.of());
        when(copies.select(person)).thenReturn(selected);
        when(copies.deletableSlackReplies(selected)).thenReturn(List.of(new ExternalDelivery(7L, REPLY)));
        var store = new SlackReplyDeletionPersonDataStore(copies, beans.getBeanProvider(SlackReplyDeletion.class));

        var frozen = store.select(person);

        assertThat(frozen.rows())
                .containsExactly(new PersonDataSelection.RowKey(Map.of("workspace_id", "7", "locator", REPLY)));
        assertThat(store.erase(frozen, person)).isOne();
        assertThat(store.export(frozen, person)).isEmpty();
    }

    /** Row 13: with Slack off on this server, nothing is frozen, and the replies stay the administrator's. */
    @Test
    void shouldFreezeNothingWithoutASlackConnection() {
        var store = new SlackReplyDeletionPersonDataStore(
                copies, new StaticListableBeanFactory().getBeanProvider(SlackReplyDeletion.class));

        assertThat(store.select(person).rows()).isEmpty();
        verifyNoInteractions(copies);
    }

    /** Row 18: live, so an erasure frozen before this store existed takes an empty selection for it. */
    @Test
    void shouldBeALiveStoreBeforeTheCopiesAreDeleted() {
        var store = new SlackReplyDeletionPersonDataStore(
                copies, new StaticListableBeanFactory().getBeanProvider(SlackReplyDeletion.class));

        assertThat(store.selectionMustStayUnchanged()).isFalse();
        assertThat(store.getOrder()).isLessThan(-210);
        assertThat(store.store()).isEqualTo(SlackReplyDeletion.STORE);
    }
}
