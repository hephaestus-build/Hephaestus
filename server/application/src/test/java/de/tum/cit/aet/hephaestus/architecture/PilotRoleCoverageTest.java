package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.stereotype.Component;

/**
 * The accounts and operations modules run in the server role. A bean that is meant for every role says so here, with
 * the reason. A bean that must survive its absence is reached through {@code ObjectProvider} or {@code Optional}
 * (server/AGENTS.md, Things that bite): a consumer on a context without the server role that takes it directly
 * crash-loops the pod.
 */
class PilotRoleCoverageTest extends HephaestusArchitectureTest {

    private static final String ROOT = "de.tum.cit.aet.hephaestus.";

    /**
     * Beans of the pilot modules that load in every runtime role. They kept this status through the move: the old
     * classes carried no server gate either. Each one is a port that other roles call, a policy or setting that every
     * role reads, an erasure or purge participant, or a bean that holds no state.
     */
    private static final Set<String> EVERY_ROLE = Set.of(
            // Identity and account lookups that connections, workspaces and practices need in every role.
            "accounts.AccountPreferencesService",
            "accounts.auth.AccountDirectoryService",
            "accounts.auth.AccountIdentityQueryService",
            "accounts.auth.AccountSummaryQueryService",
            "accounts.auth.adapter.RowSweepAdmission",
            // Shared consumers still load with the server flag off. AccountProviderRegistry reads provider
            // metadata and SourceProviderNamespaces needs registration in the caller's transaction.
            "accounts.identity.AccountProviderRegistry",
            "accounts.identity.IdentityProviderQuery",
            "accounts.identity.IdentityProviderRegistration",
            // Instance settings and policy that every role reads.
            "operations.settings.InstanceSettingsService",
            "operations.settings.OperatorStatementService",
            "operations.settings.ProviderChangesAdapter",
            "operations.settings.PublicActivityPolicyService",
            "operations.settings.PublicUsagePolicyService",
            "operations.settings.SettingsAccountErasureAdapter",
            "operations.configuration.ConfigurationReadinessEvaluator",
            "operations.release.RunningRelease",
            "operations.feature.FeatureFlagController",
            "operations.feature.FeatureFlagService",
            "operations.usage.PublicUsageService",
            "operations.usage.PublicUsageWithdrawals",
            // Product feedback ports for erasure, purge and the workspace and issue adapters.
            "operations.productfeedback.CleanupRecords",
            "operations.productfeedback.DestinationSettings",
            "operations.productfeedback.FeedbackAccountErasureAdapter",
            "operations.productfeedback.FeedbackRefs",
            "operations.productfeedback.FeedbackWorkspacePurgeAdapter",
            "operations.productfeedback.FileIssueQueue",
            "operations.productfeedback.GitHubLogins",
            "operations.productfeedback.ProductFeedbackMeters",
            // The change log and the privacy journal, fences and restrictions that writers in every role pass.
            "accounts.auditlog.internal.ConfigAuditRecorder",
            "accounts.auditlog.internal.ConfigAuditService",
            "accounts.privacy.DatabasePrivacyJournal",
            "accounts.privacy.ErasedAddressHashes",
            "accounts.privacy.ExactPersonDataCopyRecorder",
            "accounts.privacy.IdentityRestrictionService",
            "accounts.privacy.PersonRemovals",
            "accounts.privacy.PostgresPersonDataCopyFence",
            "accounts.privacy.PrivacyAccountErasureAdapter",
            "accounts.privacy.PrivacyJournalShipping",
            "accounts.privacy.spi.OwnerScope",
            // The evaluation harness. Its own condition keeps it out of every deployment.
            "operations.evaluation.EvaluationConfiguration",
            "operations.evaluation.EvaluationController");

    @Test
    void shouldGateEveryPilotBeanOnTheServerRoleExceptTheListedOnes() {
        var expected = EVERY_ROLE.stream().map(name -> ROOT + name).collect(Collectors.toCollection(TreeSet::new));
        var ungated = pilotBeans()
                .filter(type -> !type.isAnnotatedWith(ConditionalOnServerRole.class))
                .map(JavaClass::getFullName)
                .collect(Collectors.toCollection(TreeSet::new));

        var missingGate = new TreeSet<>(ungated);
        missingGate.removeAll(expected);
        var staleEntry = new TreeSet<>(expected);
        staleEntry.removeAll(ungated);

        assertThat(missingGate)
                .as("beans of the accounts and operations modules with no @ConditionalOnServerRole")
                .isEmpty();
        assertThat(staleEntry)
                .as("listed every-role beans that are gated now, or no longer a bean")
                .isEmpty();
    }

    @Test
    void shouldKeepAgentRuntimeGatesOutOfThePilotModules() {
        var gated = classes.stream()
                .filter(PilotRoleCoverageTest::isPilot)
                .filter(type -> type.isAnnotatedWith(ConditionalOnAgentRuntime.class)
                        || type.getMethods().stream()
                                .anyMatch(method -> method.isAnnotatedWith(ConditionalOnAgentRuntime.class)))
                .map(JavaClass::getFullName)
                .sorted()
                .toList();

        assertThat(gated)
                .as("pilot classes that load only with the agent runtime")
                .isEmpty();
    }

    @Test
    void shouldInjectNoServerOnlyPilotBeanIntoABeanOfEveryRole() {
        Set<JavaClass> serverOnly = pilotBeans()
                .filter(type -> type.isAnnotatedWith(ConditionalOnServerRole.class))
                .collect(Collectors.toSet());
        Set<JavaClass> unavailable = new HashSet<>(serverOnly);
        unavailable.addAll(portsOnlyServerOnlyBeansProvide(serverOnly));

        var direct = new ArrayList<String>();
        classes.stream()
                .filter(type -> !type.isInterface())
                .filter(type -> type.isMetaAnnotatedWith(Component.class))
                .filter(type -> !isConditional(type))
                .forEach(consumer -> {
                    for (var constructor : consumer.getConstructors()) {
                        constructor.getRawParameterTypes().stream()
                                .filter(unavailable::contains)
                                .forEach(parameter -> direct.add(consumer.getName() + " takes " + parameter.getName()));
                    }
                    for (JavaMethod factory : consumer.getMethods()) {
                        if (factory.isAnnotatedWith(Bean.class)) {
                            factory.getRawParameterTypes().stream()
                                    .filter(unavailable::contains)
                                    .forEach(parameter -> direct.add(consumer.getName() + "#" + factory.getName()
                                            + " takes " + parameter.getName()));
                        }
                    }
                });

        assertThat(direct.stream().sorted().toList())
                .as("beans of every role that take a server-only bean directly; use ObjectProvider or Optional")
                .isEmpty();
    }

    /**
     * An interface that only server-only beans implement is as absent as they are. An implementation that loads in
     * every role, or any implementing class that is no bean, makes the interface available and takes it off the list.
     */
    private static Set<JavaClass> portsOnlyServerOnlyBeansProvide(Set<JavaClass> serverOnly) {
        Map<JavaClass, List<JavaClass>> implementers = new HashMap<>();
        for (JavaClass type : classes) {
            if (type.isInterface() || type.getModifiers().contains(JavaModifier.ABSTRACT)) {
                continue;
            }
            for (JavaClass port : type.getAllRawInterfaces()) {
                if (port.getPackageName().startsWith(ROOT)) {
                    implementers.computeIfAbsent(port, key -> new ArrayList<>()).add(type);
                }
            }
        }
        return implementers.entrySet().stream()
                .filter(entry -> entry.getValue().stream().allMatch(serverOnly::contains))
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());
    }

    private static Stream<JavaClass> pilotBeans() {
        return classes.stream()
                .filter(PilotRoleCoverageTest::isPilot)
                .filter(type -> !type.isInterface())
                .filter(type -> type.isMetaAnnotatedWith(Component.class));
    }

    private static boolean isPilot(JavaClass type) {
        String name = type.getPackageName() + ".";
        return name.startsWith(ROOT + "accounts.") || name.startsWith(ROOT + "operations.");
    }

    private static boolean isConditional(JavaClass type) {
        return type.getAnnotations().stream()
                .anyMatch(annotation -> annotation.getRawType().isAnnotatedWith(Conditional.class)
                        || annotation.getRawType().isMetaAnnotatedWith(Conditional.class));
    }
}
