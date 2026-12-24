package de.tum.cit.aet.hephaestus.work.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.clientsession.InstalledClientKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissionRefusedException;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.CaptureRoute;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** What each client kind may capture. The host chain admits editor-host kinds only, so HTTP reaches FIGMA_PLUGIN. */
@Tag("unit")
class HostSubmissionControllerTest {

    @Test
    void shouldCaptureTeamBoardsTeamDesignsAndPrivateBoardsByPluginWithFigmaLinksForTheFigmaPlugin() {
        assertThat(HostSubmissionController.capture(InstalledClientKind.FIGMA_PLUGIN))
                .isEqualTo(new HostSubmissionController.Capture(
                        CaptureRoute.PLUGIN_CAPTURE,
                        Set.of(new ItemKind("team.board"), new ItemKind("team.design")),
                        Set.of(new ItemKind("design.board")),
                        Set.of("figma.com", "www.figma.com")));
    }

    @ParameterizedTest
    @EnumSource(
            value = InstalledClientKind.class,
            names = {"FIGMA_PLUGIN"},
            mode = EnumSource.Mode.EXCLUDE)
    void shouldRefuseAsAnUnsupportedKindWhenTheClientKindIsNoEditor(InstalledClientKind kind) {
        assertThatThrownBy(() -> HostSubmissionController.capture(kind))
                .isInstanceOfSatisfying(
                        TeamSubmissionRefusedException.class,
                        refused -> assertThat(refused.reason())
                                .isEqualTo(TeamSubmissionRefusedException.Reason.UNSUPPORTED_KIND));
    }
}
