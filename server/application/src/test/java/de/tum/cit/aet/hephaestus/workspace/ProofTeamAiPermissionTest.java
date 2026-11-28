package de.tum.cit.aet.hephaestus.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.workspace.spi.TeamAiPermission;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

@Tag("unit")
class ProofTeamAiPermissionTest {
    private final ListAppender<ILoggingEvent> logged = new ListAppender<>();
    private final Logger logger = (Logger) LoggerFactory.getLogger(ProofTeamAiPermission.class);
    private final ApplicationContextRunner server = new ApplicationContextRunner().withUserConfiguration(Config.class);

    @BeforeEach
    void listen() {
        logged.start();
        logger.addAppender(logged);
    }

    @AfterEach
    void stopListening() {
        logger.detachAppender(logged);
    }

    @Test
    void shouldPermitNoWorkspaceAndStayQuietByDefault() {
        server.run(context -> {
            var permission = context.getBean(TeamAiPermission.class);

            assertThat(permission.permitsTeamWork(7)).isFalse();
            assertThat(logged.list).isEmpty();
        });
    }

    @Test
    void shouldPermitOnlyTheListedWorkspacesAndWarnOnceWithTheirIds() {
        server.withPropertyValues("hephaestus.practice-review.team-ai.proof-workspace-ids=9,7")
                .run(context -> {
                    var permission = context.getBean(TeamAiPermission.class);

                    assertThat(permission.permitsTeamWork(7)).isTrue();
                    assertThat(permission.permitsTeamWork(9)).isTrue();
                    assertThat(permission.permitsTeamWork(8)).isFalse();
                    assertThat(logged.list).singleElement().satisfies(event -> {
                        assertThat(event.getLevel()).isEqualTo(Level.WARN);
                        assertThat(event.getFormattedMessage())
                                .contains("hephaestus.practice-review.team-ai.proof-workspace-ids", "[7, 9]");
                    });
                });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(TeamAiProofProperties.class)
    @Import(ProofTeamAiPermission.class)
    static class Config {}
}
