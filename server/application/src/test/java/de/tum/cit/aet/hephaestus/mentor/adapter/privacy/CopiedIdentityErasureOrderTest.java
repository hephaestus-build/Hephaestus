package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipWorkspaces;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonConversationReplies;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonFeedbackAnswerRedaction;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyCleanupCustody;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyLocations;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackResultErasure;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanReferenceErasure;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardReviewRequesters;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.spi.RecordedScmWork;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * A copied identity authorizes reads of what its review item kept, so erasure removes it after every review item,
 * result and copy of the practices. An erasure that stops early leaves the authorization in place.
 */
@Tag("unit")
class CopiedIdentityErasureOrderTest {

    @Test
    void shouldEraseCopiedIdentitiesAfterEveryOtherPracticesStore() {
        var stores = new PracticesPersonDataCatalog(
                        mock(NamedParameterJdbcTemplate.class),
                        JsonMapper.builder().build(),
                        mock(FeedbackCopyCleanupCustody.class),
                        mock(PersonFeedbackAnswerRedaction.class),
                        mock(PersonConversationReplies.class),
                        mock(FeedbackCopyLocations.class),
                        new PersonBindings(
                                mock(PersonIdentityResolver.class),
                                mock(AccountMembershipWorkspaces.class),
                                mock(ItemIndexService.class),
                                List.of(),
                                mock(BoardReviewRequesters.class),
                                mock(RecordedScmWork.class)),
                        mock(ScanReferenceErasure.class),
                        mock(FeedbackResultErasure.class),
                        new StaticListableBeanFactory().getBeanProvider(SlackReplyDeletion.class),
                        mock(ConversationContextLocks.class),
                        mock(OwnerScope.class))
                .contributors();
        int identities = stores.stream()
                .filter(store -> store.store().equals("review_item_copied_identity"))
                .mapToInt(PersonDataContributor::getOrder)
                .findFirst()
                .orElseThrow();

        assertThat(stores.stream()
                        .filter(store -> !store.store().equals("review_item_copied_identity"))
                        .mapToInt(PersonDataContributor::getOrder))
                .allMatch(order -> order < identities);
    }
}
