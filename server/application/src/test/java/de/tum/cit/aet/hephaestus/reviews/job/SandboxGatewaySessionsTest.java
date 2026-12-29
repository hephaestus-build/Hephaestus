package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.agentruns.gateway.WorkspaceBudgetExceededException;
import de.tum.cit.aet.hephaestus.reviews.job.SandboxWorkspaceManager.InputArchive;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@Tag("unit")
class SandboxGatewaySessionsTest {
    @TempDir
    Path temporary;

    private final SandboxGatewaySessions sessions = new SandboxGatewaySessions();

    @Test
    void shouldRetryTheSameFrozenArchiveAndRemoveItWhenCustodyEnds() throws Exception {
        UUID id = UUID.randomUUID();
        Path archive = Files.writeString(temporary.resolve("input.tar.gz"), "frozen workspace");
        long tarBytes = 1024;
        var session = sessions.register(id, new InputArchive(archive, tarBytes));
        try (session) {
            assertThat(session.inputBytes()).isEqualTo(Files.size(archive));
            assertThat(session.byteBudget()).isEqualTo(tarBytes);
            try (var first = session.download();
                    var second = session.download()) {
                assertThat(first.readAllBytes()).isEqualTo(second.readAllBytes());
            }
            assertThat(sessions.jobIds()).containsExactly(id);
            sessions.closeJob(id);
            assertThat(archive).doesNotExist();
            assertThat(sessions.jobIds()).isEmpty();
            assertThatThrownBy(session::download)
                    .isInstanceOfSatisfying(
                            ResponseStatusException.class,
                            ended -> assertThat(ended.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        }
    }

    @Test
    void shouldRefuseAnArchiveWhenItsCompressedOrUncompressedSizeExceedsTheWorkspaceBudget() throws Exception {
        Path large = Files.writeString(temporary.resolve("large.tar.gz"), "too large");
        Path small = Files.writeString(temporary.resolve("small.tar.gz"), "tiny");
        var bounded = new SandboxGatewaySessions(4);
        assertThatThrownBy(() -> bounded.register(UUID.randomUUID(), new InputArchive(large, 4)))
                .isInstanceOf(WorkspaceBudgetExceededException.class);
        assertThatThrownBy(() -> bounded.register(UUID.randomUUID(), new InputArchive(small, 5)))
                .isInstanceOf(WorkspaceBudgetExceededException.class);
        assertThat(bounded.jobIds()).isEmpty();
    }
}
