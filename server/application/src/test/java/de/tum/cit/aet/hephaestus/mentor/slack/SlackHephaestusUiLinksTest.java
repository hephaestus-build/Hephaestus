package de.tum.cit.aet.hephaestus.mentor.slack;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SlackHephaestusUiLinksTest extends BaseUnitTest {

    private static final UUID ENTRY = UUID.fromString("0f8a6c1e-3b0d-4a43-9f43-3bd1d5a0e2c4");

    private final SlackHephaestusUiLinks links =
            new SlackHephaestusUiLinks("https://heph.example/", slug -> "https://heph.example/w/" + slug);

    @Test
    void userSettingsUrl_linksToPersonalSettings() {
        assertThat(links.userSettingsUrl()).isEqualTo("https://heph.example/settings");
    }

    @Test
    void shouldLinkAHephaestusMessageOnTheWorkspaceAddress() {
        assertThat(links.conversationEntryUrl("acme", ENTRY))
                .isEqualTo("https://heph.example/w/acme/conversation?entry=" + ENTRY);
    }

    @Test
    void shouldLinkThePersonalConversationOnTheWorkspaceAddress() {
        assertThat(links.conversationUrl("acme")).isEqualTo("https://heph.example/w/acme/conversation");
    }

    @Test
    void shouldLinkNothingWithoutAWebappAddress() {
        assertThat(new SlackHephaestusUiLinks("", slug -> "/w/" + slug).conversationUrl("acme"))
                .isEmpty();
    }
}
