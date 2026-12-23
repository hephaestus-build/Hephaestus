package de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.connection.SourceConnections;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabTokenService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabTokenService.ServerAccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;

class GitLabScmTokenSourceTest extends BaseUnitTest {

    @Mock
    private GitLabTokenService tokenService;

    @BeforeEach
    void setUp() {
        when(tokenService.access(1L)).thenReturn(new ServerAccess("https://gitlab.example.test", "glpat"));
    }

    @Test
    void shouldGiveTheTokenForACloneUrlOnItsServer() {
        assertThat(new GitLabScmTokenSource(mock(SourceConnections.class), tokenService)
                        .accessToken(1L, "https://gitlab.example.test/group/project.git"))
                .contains("glpat");
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://gitlab.moved.test/group/project.git", "http://gitlab.example.test/g/p.git", ""})
    void shouldGiveNoTokenForACloneUrlOnAnotherServer(String cloneUrl) {
        assertThat(new GitLabScmTokenSource(mock(SourceConnections.class), tokenService).accessToken(1L, cloneUrl))
                .isEmpty();
    }
}
