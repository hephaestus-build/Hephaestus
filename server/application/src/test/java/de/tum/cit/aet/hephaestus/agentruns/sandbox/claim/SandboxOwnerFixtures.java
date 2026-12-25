package de.tum.cit.aet.hephaestus.agentruns.sandbox.claim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptKeyFixtures;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenIssuer;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.spi.ConversationContextShare;
import de.tum.cit.aet.hephaestus.mentor.adapter.ConversationSandboxCopiesAdapter;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationSandboxCopies;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationContext;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** The real sandbox owner over the test database, without calls to a Kubernetes cluster. */
public final class SandboxOwnerFixtures {
    private SandboxOwnerFixtures() {}

    public static AgentSandboxes owner(ApplicationContext beans, AttemptTokenIssuer issuer) {
        return owner(beans, issuer, beans.getBean(AgentRuns.class));
    }

    public static AgentSandboxes owner(ApplicationContext beans, AttemptTokenIssuer issuer, AgentRuns runs) {
        return owner(beans, issuer, runs, mock(SandboxClaims.class));
    }

    public static AgentSandboxes owner(
            ApplicationContext beans, AttemptTokenIssuer issuer, AgentRuns runs, SandboxClaims claims) {
        return new AgentSandboxes(
                beans.getBean(AgentSandboxRepository.class),
                beans.getBean(WorkspaceLocks.class),
                runs,
                claims,
                issuer,
                beans.getBean(TransactionTemplate.class),
                "http://gateway:8081",
                host -> "10.43.0.12",
                new SimpleMeterRegistry());
    }

    /** The real reaper over the test database, with the context's capacity limits and these claims. */
    public static AgentSandboxReaper reaper(ApplicationContext beans, SandboxClaims claims) {
        var runs = beans.getBean(AgentRuns.class);
        var issuer = new AttemptTokenIssuer(AttemptKeyFixtures.keyring());
        return new AgentSandboxReaper(
                beans.getBean(AgentSandboxRepository.class),
                owner(beans, issuer, runs, claims),
                claims,
                runs.capacity(),
                beans.getBean(TransactionTemplate.class),
                new SimpleMeterRegistry());
    }

    /** The real reaper of one workspace's sandboxes, with the context's capacity limits and these claims. */
    public static AgentSandboxReaper reaper(ApplicationContext beans, SandboxClaims claims, long workspaceId) {
        var runs = beans.getBean(AgentRuns.class);
        var issuer = new AttemptTokenIssuer(AttemptKeyFixtures.keyring());
        return new AgentSandboxReaper(
                rowsOf(beans, workspaceId),
                owner(beans, issuer, runs, claims),
                claims,
                runs.capacity(),
                beans.getBean(TransactionTemplate.class),
                new SimpleMeterRegistry());
    }

    /**
     * The rows as a pass over the instance reads them, without the sandboxes of other workspaces: a pass also takes
     * those of the tests beside this one. The two statements that pick rows up to a limit run with their own text and
     * one more condition, because a filter after them comes too late: they have already taken the rows of the others.
     */
    static AgentSandboxRepository rowsOf(ApplicationContext beans, long workspaceId) {
        var rows = beans.getBean(AgentSandboxRepository.class);
        var statements = new NamedParameterJdbcTemplate(beans.getBean(JdbcTemplate.class));
        var transactions = beans.getBean(TransactionTemplate.class);
        var own = mock(AgentSandboxRepository.class, delegatesTo(rows));
        doAnswer(call -> transactions.execute(status -> statements.query(
                        ofOneWorkspace("retire"),
                        new MapSqlParameterSource("ownWorkspace", workspaceId)
                                .addValue("startSeconds", call.getArgument(0))
                                .addValue("idleSeconds", call.getArgument(1))
                                .addValue("conversationIdleSeconds", call.getArgument(2))
                                .addValue("batch", call.getArgument(3)),
                        (row, number) -> taken(row, Objects.requireNonNull(row.getString("reason"))))))
                .when(own)
                .retire(anyLong(), anyLong(), anyLong(), anyInt());
        doAnswer(call -> transactions.execute(status -> statements
                        .query(
                                ofOneWorkspace("retireIdleConversation"),
                                new MapSqlParameterSource("ownWorkspace", workspaceId),
                                (row, number) -> taken(row, "idle"))
                        .stream()
                        .findFirst()))
                .when(own)
                .retireIdleConversation();
        doAnswer(call -> rows.findRows().stream()
                        .filter(row -> row.getWorkspaceId() == workspaceId)
                        .toList())
                .when(own)
                .findRows();
        doAnswer(call -> rows.findDeleting(Integer.MAX_VALUE).stream()
                        .filter(row -> row.getWorkspaceId() == workspaceId)
                        .limit(call.<Integer>getArgument(0))
                        .toList())
                .when(own)
                .findDeleting(anyInt());
        var snapshot = new TransactionTemplate(beans.getBean(PlatformTransactionManager.class));
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        doAnswer(call -> snapshot.execute(status -> rows.countLive(call.getArgument(0))
                        - Math.toIntExact(rows.findRows().stream()
                                .filter(row -> row.getWorkspaceId() != workspaceId)
                                .filter(row -> row.getKind().equals(call.getArgument(0)))
                                .count())))
                .when(own)
                .countLive(anyString());
        return own;
    }

    private static final Pattern PICKED_SANDBOXES = Pattern.compile("FROM agent_sandbox (\\w) *\\R *WHERE ");

    /** The text of a statement of the repository, which picks only the sandboxes of {@code :ownWorkspace}. */
    private static String ofOneWorkspace(String statement) {
        String text = Arrays.stream(AgentSandboxRepository.class.getDeclaredMethods())
                .filter(method -> method.getName().equals(statement))
                .map(method -> Objects.requireNonNull(method.getAnnotation(Query.class))
                        .value())
                .findFirst()
                .orElseThrow();
        assertThat(PICKED_SANDBOXES.matcher(text).results())
                .as("the one place where %s picks sandboxes", statement)
                .hasSize(1);
        return PICKED_SANDBOXES.matcher(text).replaceFirst("$0$1.workspace_id = :ownWorkspace AND ");
    }

    private static Taken taken(ResultSet row, String reason) throws SQLException {
        return new Taken(
                Objects.requireNonNull(row.getObject("id", UUID.class)),
                row.getLong("workspaceId"),
                Objects.requireNonNull(row.getString("subjectKey")),
                Objects.requireNonNull(row.getString("kind")),
                Objects.requireNonNull(row.getString("claimName")),
                Objects.requireNonNull(row.getString("state")),
                Objects.requireNonNull(row.getObject("shutdownAt", OffsetDateTime.class))
                        .toInstant(),
                reason);
    }

    private record Taken(
            UUID getId,
            long getWorkspaceId,
            String getSubjectKey,
            String getKind,
            String getClaimName,
            String getState,
            Instant getShutdownAt,
            String getReason)
            implements AgentSandboxRepository.RetiredRow {}

    public static ConversationSandboxCopies revocations(ApplicationContext beans, @Nullable AgentSandboxes owner) {
        return new ConversationSandboxCopiesAdapter(new ConversationSandboxRevocations(
                beans.getBean(AgentSandboxRepository.class),
                beans.getBean(ConversationContextShare.class),
                beans.getBean(PlatformTransactionManager.class),
                owner));
    }
}
