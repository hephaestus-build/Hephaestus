package de.tum.cit.aet.hephaestus.core.auth.clientsession;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** What each kind of installed client is allowed (ADR 0048, ADR 0175 rules 3 and 4), case table I5, I6 and I7. */
class InstalledClientKindTest extends BaseUnitTest {

    @Test
    void shouldGiveOnlyTheEditorHostAGraceAndALifetime() {
        assertThat(InstalledClientKind.FIGMA_PLUGIN.refreshGrace()).isEqualTo(Duration.ofSeconds(60));
        assertThat(InstalledClientKind.FIGMA_PLUGIN.idleLapse()).isEqualTo(Duration.ofDays(30));
        assertThat(InstalledClientKind.FIGMA_PLUGIN.absoluteLifetime()).isEqualTo(Duration.ofDays(90));
        assertThat(InstalledClientKind.BROWSER_EXTENSION.refreshGrace()).isEqualTo(Duration.ZERO);
        assertThat(InstalledClientKind.MCP_CLIENT.refreshGrace()).isEqualTo(Duration.ZERO);
    }

    @Test
    void shouldGiveOnlyTheEditorHostScopesAndNeverAnAdminScope() {
        assertThat(InstalledClientKind.FIGMA_PLUGIN.scopes())
                .containsExactly(HostScope.SUBMIT, HostScope.READ_FEEDBACK, HostScope.MENTOR_CONVERSATION);
        assertThat(InstalledClientKind.BROWSER_EXTENSION.scopes()).isEmpty();
        assertThat(InstalledClientKind.MCP_CLIENT.scopes()).isEmpty();
        assertThat(Arrays.stream(HostScope.values()).map(HostScope::value)).noneMatch(value -> value.contains("admin"));
    }

    @Test
    void shouldCallOnlyTheFigmaPluginAnEditorHost() {
        assertThat(Arrays.stream(InstalledClientKind.values()).filter(InstalledClientKind::isEditorHost))
                .containsExactly(InstalledClientKind.FIGMA_PLUGIN);
    }
}
