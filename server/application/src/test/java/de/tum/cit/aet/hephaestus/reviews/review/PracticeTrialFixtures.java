package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@Import(AgentRuntimeTestSupport.class)
abstract class PracticeTrialFixtures extends AbstractWorkspaceIntegrationTest {

    protected static final String OUTLINE = "https://wiki.example.com";

    @DynamicPropertySource
    static void outline(DynamicPropertyRegistry registry) {
        // The shared doubles of the evidence sources and the evidence storage.
        registry.add("hephaestus.review.test", () -> "true");
        registry.add("hephaestus.llm.egress.allow-loopback", () -> "true");
        registry.add("hephaestus.integration.outline.enabled", () -> "true");
        registry.add("hephaestus.integration.outline.allowed-origins", () -> OUTLINE);
    }

    @Autowired
    @FixtureSql.Rows
    protected JdbcTemplate jdbc;

    @Autowired
    protected AgentRuntimeTestSupport runtime;

    @Autowired
    private WorkspaceRepository workspaces;

    @AfterEach
    void clearContext() {
        WorkspaceContextHolder.clearContext();
    }

    protected record TrialWorkspace(Workspace workspace, ProviderUser admin) {}

    protected TrialWorkspace trialWorkspace() {
        var github = ensureGitHubProvider();
        String slug = "practice-trial-" + System.nanoTime();
        ProviderUser admin = persistUser(slug + "-admin");
        Workspace workspace = createWorkspace(slug, "Practice trial", slug + "-org", AccountType.ORG, admin);
        workspace.getFeatures().setPracticesEnabled(true);
        workspace = workspaces.saveAndFlush(workspace);
        ensureMembership(workspace, admin, Membership.WorkspaceRole.ADMIN);
        connectActivitySource(workspace, github);
        runtime.bindReviewModel(workspace);
        return new TrialWorkspace(workspace, admin);
    }
}
