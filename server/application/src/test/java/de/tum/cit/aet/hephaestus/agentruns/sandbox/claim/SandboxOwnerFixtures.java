package de.tum.cit.aet.hephaestus.agentruns.sandbox.claim;

import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenIssuer;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.spi.ConversationContextShare;
import de.tum.cit.aet.hephaestus.mentor.adapter.ConversationSandboxCopiesAdapter;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationSandboxCopies;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.jspecify.annotations.Nullable;
import org.mockito.Mockito;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The real sandbox owner over the test database, without calls to a Kubernetes cluster. */
public final class SandboxOwnerFixtures {
    private SandboxOwnerFixtures() {}

    public static TestSandboxes owner(ApplicationContext beans, AttemptTokenIssuer issuer) {
        return owner(beans, issuer, beans.getBean(AgentRuns.class));
    }

    public static TestSandboxes owner(ApplicationContext beans, AttemptTokenIssuer issuer, AgentRuns runs) {
        return owner(beans, issuer, runs, Mockito.mock(SandboxClaims.class));
    }

    public static TestSandboxes owner(
            ApplicationContext beans, AttemptTokenIssuer issuer, AgentRuns runs, SandboxClaims claims) {
        return new TestSandboxes(
                beans.getBean(AgentSandboxRepository.class),
                beans.getBean(WorkspaceLocks.class),
                runs,
                claims,
                issuer,
                beans.getBean(TransactionTemplate.class),
                "http://127.0.0.1:" + beans.getEnvironment().getRequiredProperty("hephaestus.sandbox.gateway.port"),
                new SimpleMeterRegistry());
    }

    public static ConversationSandboxCopies revocations(ApplicationContext beans, @Nullable AgentSandboxes owner) {
        return new ConversationSandboxCopiesAdapter(new ConversationSandboxRevocations(
                beans.getBean(AgentSandboxRepository.class),
                beans.getBean(ConversationContextShare.class),
                beans.getBean(PlatformTransactionManager.class),
                owner));
    }
}
