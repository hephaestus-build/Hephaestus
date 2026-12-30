package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import io.fabric8.kubernetes.client.KubernetesClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

// The agent runtime without a cluster, as AgentRuntimeWithoutCluster builds it; the sandbox is the runner stub.
@MockitoBean(name = "sandboxKubernetesClient", types = KubernetesClient.class, enforceOverride = true)
@Import({AgentRuntimeTestSupport.class, AgentRuntimeTestSupport.Sandbox.class})
abstract class PracticeTrialFixtures extends AbstractWorkspaceIntegrationTest {

    private static final int GATEWAY_PORT = FixedGatewayPort.pick();
    protected static final String OUTLINE = "https://wiki.example.com";

    @DynamicPropertySource
    static void agentJobs(DynamicPropertyRegistry registry) {
        registry.add("hephaestus.agent.enabled", () -> "true");
        registry.add("hephaestus.sandbox.gateway.port", () -> GATEWAY_PORT);
        registry.add("hephaestus.agent.sandbox.gateway-url", () -> "http://127.0.0.1:" + GATEWAY_PORT);
        registry.add("hephaestus.sandbox.kubernetes.namespace", () -> "practice-trial");
        registry.add("hephaestus.llm.egress.allow-loopback", () -> "true");
        registry.add("hephaestus.integration.outline.enabled", () -> "true");
        registry.add("hephaestus.integration.outline.allowed-origins", () -> OUTLINE);
    }

    @Autowired
    protected ReviewSandboxStub sandbox;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected AgentRuntimeTestSupport runtime;

    @Autowired
    private WorkspaceRepository workspaces;

    @BeforeEach
    void resetSandbox() {
        sandbox.reset();
    }

    @AfterEach
    void clearContext() {
        WorkspaceContextHolder.clearContext();
    }

    protected record TrialWorkspace(Workspace workspace, User admin) {}

    protected TrialWorkspace trialWorkspace() {
        var github = ensureGitHubProvider();
        String slug = "practice-trial-" + System.nanoTime();
        User admin = persistUser(slug + "-admin");
        Workspace workspace = createWorkspace(slug, "Practice trial", slug + "-org", AccountType.ORG, admin);
        workspace.getFeatures().setPracticesEnabled(true);
        workspace = workspaces.saveAndFlush(workspace);
        ensureMembership(workspace, admin, Membership.WorkspaceRole.ADMIN);
        connectActivitySource(workspace, github);
        runtime.bindReviewModel(workspace);
        return new TrialWorkspace(workspace, admin);
    }
}
