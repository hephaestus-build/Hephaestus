package de.tum.cit.aet.hephaestus.mentoring.privacy.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.privacy.TestDataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackDeliveries;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** Which replies an erasure freezes for Hephaestus to delete (#5447 C1, #5842). */
class SlackReplyDeletionPersonDataStoreTest extends BaseUnitTest {
    private static final String REPLY =
            "slack:T0TEAM/D0DM/1700000000.000100?question=0b1c2d3e-0000-4000-8000-000000000001";

    private final PersonScope person = new PersonScope(42L, List.of(), List.of());

    @Test
    void shouldFreezeEachDeletableReplyByItsWorkspaceAndLocator() {
        var beans = new StaticListableBeanFactory();
        beans.addBean("deletion", (SlackReplyDeletion)
                (workspace, locator, admit) -> new SlackReplyDeletion.Outcome.Deleted());
        var deliveries = mock(SlackDeliveries.class);
        when(deliveries.forAccount(42L))
                .thenReturn(new SlackDeliveries.Status(false, List.of(new ExternalDelivery(7L, REPLY))));
        var store = new SlackReplyDeletionPersonDataStore(deliveries, beans.getBeanProvider(SlackReplyDeletion.class));

        var frozen = store.select(person);

        assertThat(frozen.rows())
                .containsExactly(new PersonDataSelection.RowKey(Map.of("workspace_id", "7", "locator", REPLY)));
        assertThat(store.erase(frozen, person)).isOne();
        assertThat(store.export(frozen, person)).isEmpty();
    }

    /**
     * #5842: an answer in the person's own DM is frozen once. The line of a DM's unconfirmed answers is frozen for the
     * administrator, with the count of all of them.
     */
    @Test
    void shouldFreezeEachOwnAnswerOnceAndTheLineOfTheUnconfirmedOnes() {
        String unconfirmed = "slack:T0TEAM/D0DM?after=1700000000.000400&answers=2";
        String other = "slack:T0TEAM/D0DM/1700000000.000300?question=0b1c2d3e-0000-4000-8000-000000000002";
        var beans = new StaticListableBeanFactory();
        beans.addBean("deletion", (SlackReplyDeletion)
                (workspace, locator, admit) -> new SlackReplyDeletion.Outcome.Deleted());
        var first = new ExternalDelivery(8L, "slack:T0TEAM/D0DM?after=1700000000.000400&answers=1");
        var second = new ExternalDelivery(8L, "slack:T0TEAM/D0DM?after=1700000000.000500&answers=1");
        var actions = mock(SlackDeliveries.class);
        when(actions.forAccount(42L))
                .thenReturn(new SlackDeliveries.Status(
                        false,
                        List.of(
                                new ExternalDelivery(7L, REPLY),
                                new ExternalDelivery(7L, REPLY),
                                new ExternalDelivery(8L, other),
                                first,
                                second,
                                new ExternalDelivery(9L, first.locator()),
                                new ExternalDelivery(8L, "slack:conversation/0b1c2d3e-0000-4000-8000-000000000003"))));
        var store = new SlackReplyDeletionPersonDataStore(actions, beans.getBeanProvider(SlackReplyDeletion.class));

        assertThat(store.select(person).rows())
                .containsExactly(
                        new PersonDataSelection.RowKey(Map.of("workspace_id", "7", "locator", REPLY)),
                        new PersonDataSelection.RowKey(Map.of("workspace_id", "8", "locator", other)),
                        new PersonDataSelection.RowKey(Map.of("workspace_id", "8", "locator", unconfirmed)),
                        new PersonDataSelection.RowKey(Map.of("workspace_id", "9", "locator", first.locator())));
    }

    /** Row 13: with Slack off on this server, nothing deletes a reply, so each reply stays with its own store. */
    @Test
    void shouldFreezeOnlyTheLineOfTheUnconfirmedAnswersWithoutASlackConnection() {
        String line = "slack:T0TEAM/D0DM?after=1700000000.000400&answers=1";
        var actions = mock(SlackDeliveries.class);
        when(actions.forAccount(42L))
                .thenReturn(new SlackDeliveries.Status(
                        false, List.of(new ExternalDelivery(7L, REPLY), new ExternalDelivery(7L, line))));
        var store = new SlackReplyDeletionPersonDataStore(
                actions, new StaticListableBeanFactory().getBeanProvider(SlackReplyDeletion.class));

        assertThat(store.select(person).rows())
                .containsExactly(new PersonDataSelection.RowKey(Map.of("workspace_id", "7", "locator", line)));
    }

    /** Row 18: live, so a reply that is sent after the preview does not refuse the confirmation. */
    @Test
    void shouldBeALiveStoreBeforeTheMessagesAreDeleted() {
        var store = new SlackReplyDeletionPersonDataStore(
                mock(SlackDeliveries.class), new StaticListableBeanFactory().getBeanProvider(SlackReplyDeletion.class));

        assertThat(store.selectionMustStayUnchanged()).isFalse();
        assertThat(TestDataOwner.position(store.store())).isLessThan(TestDataOwner.position("slack_message"));
        assertThat(store.store()).isEqualTo(SlackReplyDeletion.STORE);
    }
}
