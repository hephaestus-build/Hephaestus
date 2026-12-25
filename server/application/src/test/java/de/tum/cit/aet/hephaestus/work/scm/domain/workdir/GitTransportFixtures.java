package de.tum.cit.aet.hephaestus.work.scm.domain.workdir;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.security.ScmEgressProperties;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import java.util.List;
import org.eclipse.jgit.util.FS;
import org.mockito.Answers;
import org.mockito.Mockito;
import org.springframework.mock.env.MockEnvironment;

/** The production fetch check, with an empty operator list. */
public final class GitTransportFixtures {
    static {
        // JGit measures the clock of a file system for 3 s when it first sees one. In the background it assumes a
        // coarse clock until then, which costs only a second look at a file.
        FS.FileStoreAttributes.setBackground(true);
    }

    private GitTransportFixtures() {}

    public static PersonDataCopyFence copyFence() {
        return Mockito.mock(PersonDataCopyFence.class, Answers.RETURNS_MOCKS);
    }

    public static GuardedGitTransport guarded() {
        return new GuardedGitTransport(
                new ScmServerEndpointPolicy(new MockEnvironment(), new ScmEgressProperties(List.of())));
    }

    /**
     * The production fetch check with the e2e SCM simulator on this loopback port: the one origin that may serve Git
     * over plain HTTP, as the e2e profile configures it.
     */
    public static GuardedGitTransport simulator(int port) {
        var environment = new MockEnvironment().withProperty("hephaestus.e2e.scm-origin", "http://127.0.0.1:" + port);
        environment.setActiveProfiles("e2e");
        return new GuardedGitTransport(new ScmServerEndpointPolicy(environment, new ScmEgressProperties(List.of())));
    }
}
