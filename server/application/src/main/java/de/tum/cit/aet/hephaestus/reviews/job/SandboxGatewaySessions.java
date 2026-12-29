package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.gateway.WorkspaceBudgetExceededException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.reviews.job.SandboxWorkspaceManager.InputArchive;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
@ConditionalOnAgentRuntime
public class SandboxGatewaySessions {

    public static final long WORKSPACE_BYTE_BUDGET = 512L * 1024 * 1024;
    private final long workspaceByteBudget;

    public SandboxGatewaySessions() {
        this(WORKSPACE_BYTE_BUDGET);
    }

    SandboxGatewaySessions(long workspaceByteBudget) {
        if (workspaceByteBudget <= 0) throw new IllegalArgumentException("Workspace budget must be positive");
        this.workspaceByteBudget = workspaceByteBudget;
    }

    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();

    /** Keeps this replica's frozen input archive until its custody is released. */
    public Session register(UUID id, InputArchive archive) throws IOException {
        var session = new Session(id, archive);
        if (sessions.putIfAbsent(id, session) != null)
            throw new IllegalStateException("Gateway session already exists for this job");
        return session;
    }

    /** Jobs whose archives this server still holds, also when their attempt folders have already gone. */
    public Set<UUID> jobIds() {
        return Set.copyOf(sessions.keySet());
    }

    /** Removes the local archive before a job's evidence removal is acknowledged. */
    public void closeJob(UUID jobId) {
        Session session = sessions.get(jobId);
        if (session == null) return;
        try {
            session.close();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private void requireBudget(long bytes) {
        if (bytes < 0 || bytes > workspaceByteBudget)
            throw new WorkspaceBudgetExceededException(bytes, workspaceByteBudget);
    }

    /** A local input archive only; results are admitted without a replica session. */
    public final class Session implements AutoCloseable {
        private final UUID id;
        private final Path archivePath;
        private final long inputBytes;
        private final long byteBudget;
        private boolean closed;

        private Session(UUID id, InputArchive archive) throws IOException {
            this.id = id;
            this.archivePath = archive.path();
            this.inputBytes = Files.size(archivePath);
            this.byteBudget = Math.max(inputBytes, archive.tarBytes());
            requireBudget(byteBudget);
        }

        public long inputBytes() {
            return inputBytes;
        }

        public long byteBudget() {
            return byteBudget;
        }

        public synchronized InputStream download() throws IOException {
            if (closed) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            return Files.newInputStream(archivePath);
        }

        @Override
        public synchronized void close() throws IOException {
            closed = true;
            Files.deleteIfExists(archivePath);
            sessions.remove(id, this);
        }
    }
}
