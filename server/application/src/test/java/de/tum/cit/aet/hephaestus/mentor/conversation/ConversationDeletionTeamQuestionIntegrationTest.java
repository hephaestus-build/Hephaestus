package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProviderRepository;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * A member's question in a team discussion belongs to the team's place, not to the member's own conversation, so the
 * member's delete of their conversation leaves it alone.
 */
class ConversationDeletionTeamQuestionIntegrationTest extends AbstractTeamDiscussionStorageIntegrationTest {

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConversationDeletions deletions;

    @Autowired
    private ConversationEntryRepository entryRepository;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Test
    void shouldKeepAMembersTeamQuestionWhenTheMemberDeletesTheirConversation() {
        // A write to a conversation needs the developer's linked sign-in.
        var link = new Identity();
        link.setAccount(accounts.findById(author).orElseThrow());
        link.setProviderId(Objects.requireNonNull(
                IdentityProviderFixtures.gitHub(providers).getId()));
        link.setProviderUserKey("developer-" + author);
        identities.saveAndFlush(link);
        UUID question = insert(member(1));
        Conversation main = conversations.findOrCreateMain(place.id(), author);
        ConversationEntry own = turns.submit(
                        place.id(),
                        main.getId(),
                        new ConversationTurnService.Question(
                                ConversationTurn.Surface.APP,
                                "My own question",
                                UUID.randomUUID().toString(),
                                null,
                                null))
                .question();

        deletions.delete(place.id(), author);

        assertThat(entryRepository.findById(own.getId()).orElseThrow().isRedacted())
                .isTrue();
        assertThat(row(question))
                .containsEntry("body", "We keep it")
                .containsEntry("author_account_id", author)
                .containsEntry("redacted_at", null);
    }
}
