package de.tum.cit.aet.hephaestus.agentruns.sandbox.claim;

import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptKeyFixtures;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptSigningKey;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenIssuer;
import de.tum.cit.aet.hephaestus.agentruns.practices.spi.ConversationContextShare;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.mentor.agent.adapter.ConversationSandboxCopiesAdapter;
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

    public static AgentSandboxes owner(ApplicationContext beans, AttemptTokenIssuer issuer) {
        return owner(beans, issuer, beans.getBean(AgentRuns.class));
    }

    public static AgentSandboxes owner(ApplicationContext beans, AttemptTokenIssuer issuer, AgentRuns runs) {
        return owner(beans, issuer, runs, Mockito.mock(SandboxClaims.class));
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
        var issuer = new AttemptTokenIssuer(AttemptKeyFixtures.keyring(AttemptSigningKey.generate()));
        return new AgentSandboxReaper(
                beans.getBean(AgentSandboxRepository.class),
                owner(beans, issuer, runs, claims),
                claims,
                runs.capacity(),
                beans.getBean(TransactionTemplate.class),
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
