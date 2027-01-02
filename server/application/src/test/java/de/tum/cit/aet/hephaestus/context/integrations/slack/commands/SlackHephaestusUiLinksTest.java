package de.tum.cit.aet.hephaestus.context.integrations.slack.commands;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;

class SlackHephaestusUiLinksTest extends BaseUnitTest {

    private final SlackHephaestusUiLinks links = new SlackHephaestusUiLinks("https://heph.example/");

    @Test
    void userSettingsUrl_linksToPersonalSettings() {
        assertThat(links.userSettingsUrl()).isEqualTo("https://heph.example/settings");
    }
}
