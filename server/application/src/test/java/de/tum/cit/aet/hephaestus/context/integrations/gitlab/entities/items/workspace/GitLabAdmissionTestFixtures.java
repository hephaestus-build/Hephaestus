package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.RepositoryReads;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.mockito.ArgumentMatchers;

/** Explicit original permits for unit tests. SQL authority is tested in the integration tier. */
public final class GitLabAdmissionTestFixtures {
    private GitLabAdmissionTestFixtures() {}

    public static GitLabProjectAdmission.ConnectionRead connection(
            GitLabProjectAdmission admission, long workspaceId, long serverId, String group) {
        var read = new GitLabProjectAdmission.ConnectionRead(
                new ConnectionFencingToken(1L, IntegrationKind.GITLAB, 0L, 0L),
                workspaceId,
                serverId,
                "https://gitlab.example",
                group,
                Map.of());
        lenient().when(admission.captureConnection(workspaceId, serverId)).thenReturn(Optional.of(read));
        lenient().when(admission.renewed(read)).thenReturn(read);
        lenient()
                .when(admission.beginRepositoryReads(read))
                .thenReturn(new RepositoryReads(workspaceId, serverId, Instant.EPOCH, Map.of()));
        lenient()
                .doAnswer(invocation -> {
                    Supplier<?> write = invocation.getArgument(1);
                    return Optional.ofNullable(write.get());
                })
                .when(admission)
                .writeGroup(eq(read), ArgumentMatchers.<Supplier<@Nullable Object>>any());
        return read;
    }

    public static void discovery(
            GitLabProjectAdmission admission,
            GitLabProjectAdmission.ConnectionRead read,
            long nativeId,
            String path,
            String serverUrl) {
        lenient()
                .doAnswer(invocation -> {
                    Supplier<?> write = invocation.getArgument(4);
                    return Optional.ofNullable(write.get());
                })
                .when(admission)
                .discover(
                        eq(read),
                        eq(nativeId),
                        eq(path),
                        eq(serverUrl),
                        ArgumentMatchers.<Supplier<@Nullable Object>>any());
    }

    public static GitLabProjectAdmission.ProjectRead permit(
            GitLabProjectAdmission admission, long workspaceId, Project project, long connectedProjectId) {
        String path = project.getPathWithNamespace();
        var read = new GitLabProjectAdmission.ProjectRead(
                new GitLabProjectAdmission.ConnectionRead(
                        new ConnectionFencingToken(1L, IntegrationKind.GITLAB, 0L, 0L),
                        workspaceId,
                        1L,
                        "https://gitlab.example",
                        path.split("/", -1)[0],
                        Map.of("id:" + project.getNativeId(), Set.of(connectedProjectId))),
                project.getId(),
                project.getNativeId(),
                connectedProjectId);
        lenient().when(admission.capture(workspaceId, project)).thenReturn(Optional.of(read));
        lenient()
                .when(admission.capture(eq(workspaceId), eq(project.getId().longValue()), any()))
                .thenReturn(Optional.of(read));
        grant(admission, read);
        return read;
    }

    /** Renews the token of {@code start}: a job goes on with it, but only the returned read may write. */
    public static GitLabProjectAdmission.ProjectRead renew(
            GitLabProjectAdmission admission, GitLabProjectAdmission.ProjectRead start) {
        var began = start.connection();
        var token = began.fencingToken();
        var renewed = new GitLabProjectAdmission.ProjectRead(
                new GitLabProjectAdmission.ConnectionRead(
                        new ConnectionFencingToken(
                                token.connectionId(),
                                token.kind(),
                                token.lifecycleGeneration(),
                                token.credentialGeneration() + 1),
                        began.workspaceId(),
                        began.serverId(),
                        began.serverUrl(),
                        began.groupPath(),
                        began.originalMonitors()),
                start.repositoryId(),
                start.nativeId(),
                start.monitorId());
        grant(admission, renewed);
        lenient().doReturn(renewed).when(admission).renewed(start);
        lenient().doReturn(true).when(admission).current(start);
        lenient().doReturn(false).when(admission).hold(start);
        return renewed;
    }

    private static void grant(GitLabProjectAdmission admission, GitLabProjectAdmission.ProjectRead read) {
        lenient().doReturn(read).when(admission).renewed(read);
        lenient().doReturn(true).when(admission).hold(read);
        lenient().doAnswer(invocation -> admission.hold(read)).when(admission).current(read);
        lenient()
                .doAnswer(invocation -> {
                    if (!admission.hold(read)) return false;
                    Runnable write = invocation.getArgument(1);
                    write.run();
                    return true;
                })
                .when(admission)
                .runWrite(eq(read), any());
        lenient()
                .doAnswer(invocation -> {
                    if (!admission.hold(read)) return Optional.empty();
                    Supplier<?> write = invocation.getArgument(1);
                    return Optional.ofNullable(write.get());
                })
                .when(admission)
                .write(eq(read), ArgumentMatchers.<Supplier<@Nullable Object>>any());
    }
}
