package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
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
 * The server role loads the beans of Accounts, Operations and the packages that moved out of them.
 * List the beans that other roles also load and give the reason. Use {@code ObjectProvider} or {@code Optional}
 * when a consumer can run without a server bean. A direct dependency prevents that role from starting.
 */
class PilotRoleCoverageTest extends HephaestusArchitectureTest {

    private static final String ROOT = "de.tum.cit.aet.hephaestus.";

    /**
     * Beans of the pilot modules that load in every runtime role.
     */
    private static final Set<String> EVERY_ROLE = Set.of(
            // Identity and account lookups that connections, workspaces and practices need in every role.
            "accounts.account.AccountPreferencesService",
            "accounts.account.auth.AccountDirectoryService",
            "accounts.identities.auth.AccountIdentityQueryService",
            // The operator statement supplies workspace support resources in every role.
            "accounts.account.auth.AccountRoleHoldService",
            "accounts.account.auth.AccountSummaryQueryService",
            "accounts.privacy.adapter.RowSweepAdmission",
            // Any role that runs Liquibase at startup must check existing keys before repairing the sweep key.
            "accounts.sessions.jwt.SigningKeyCheck",
            // Shared consumers still load with the server flag off. AccountProviderRegistry reads provider
            // metadata and SourceProviderNamespaces needs registration in the caller's transaction.
            "accounts.identities.AccountProviderRegistry",
            "accounts.identities.IdentityProviderQuery",
            "accounts.identities.IdentityProviderRegistration",
            // Work that has no organization yet finds it here, also in the roles for webhooks and workers.
            "organizations.organization.OrganizationEntries",
            // Instance settings and policy that every role reads.
            "accounts.account.operator.OperatorStatementService",
            "operations.installation.settings.PublicUsagePolicyService",
            "operations.installation.configuration.ConfigurationReadinessEvaluator",
            "operations.releases.RunningRelease",
            // Product feedback ports for erasure, purge and the workspace and issue adapters.
            "operations.productfeedback.DestinationSettings",
            "operations.productfeedback.FeedbackRefs",
            "operations.productfeedback.FileIssueQueue",
            "operations.productfeedback.GitHubLogins",
            "operations.productfeedback.IssueErasure",
            "operations.productfeedback.ProductFeedbackMeters",
            "operations.productfeedback.ReportIssues",
            // Connection readers check each person's AI choice before they return work.
            "accounts.privacy.LinkedPersonAiChoices",
            // Configuration changes need an audit actor in each role.
            "accounts.account.access.AccountAuditCaller",
            // The change log and the privacy journal, fences and restrictions that writers in every role pass.
            "platform.audit.config.ConfigAuditRecorder",
            "platform.audit.config.ConfigAuditService",
            "accounts.privacy.DatabasePrivacyJournal",
            "platform.privacy.ErasedAddressHashes",
            "platform.privacy.ExactPersonDataCopyRecorder",
            "platform.privacy.IdentityRestrictionService",
            "accounts.privacy.PersonRemovals",
            "platform.privacy.PostgresPersonDataCopyFence",
            "accounts.privacy.PrivacyJournalShipping",
            "accounts.privacy.AccountOwnerScope",
            // The evaluation harness. Its own condition keeps it out of every deployment.
            "evaluation.runs.scenario.EvaluationConfiguration",
            "evaluation.runs.scenario.EvaluationController");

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
                .as("pilot beans with no @ConditionalOnServerRole")
                .isEmpty();
        assertThat(staleEntry)
                .as("listed every-role beans that are gated now, or no longer a bean")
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
        // Keep the rule on the packages that moved out of Accounts and Operations.
        return name.startsWith(ROOT + "accounts.")
                || name.startsWith(ROOT + "operations.")
                || name.startsWith(ROOT + "platform.audit.")
                || name.startsWith(ROOT + "platform.privacy.")
                || name.startsWith(ROOT + "evaluation.runs.scenario.")
                || name.startsWith(ROOT + "organizations.organization.");
    }

    private static boolean isConditional(JavaClass type) {
        return type.getAnnotations().stream()
                .anyMatch(annotation -> annotation.getRawType().isAnnotatedWith(Conditional.class)
                        || annotation.getRawType().isMetaAnnotatedWith(Conditional.class));
    }
}
