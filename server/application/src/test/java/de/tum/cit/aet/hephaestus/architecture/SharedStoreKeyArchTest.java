package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.domain.JavaParameterizedType;
import com.tngtech.archunit.core.domain.JavaType;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.cache.annotation.Cacheable;

/**
 * A store in memory outlives the request that filled it, and no tenancy check reads it. Thus its key says whose value
 * it holds: a record with a {@code workspaceId}, or a UUID, which names one row. Any other key type stands in
 * {@link #EXPLAINED} with the reason why it cannot serve one workspace's value to another.
 *
 * <p>The rule sees the type of a key, not the value that a caller passes. It sees Caffeine caches, Spring caches and
 * the map fields of a class that creates a {@link ConcurrentHashMap}. It does not see a plain map that a class guards
 * with its own lock.
 */
class SharedStoreKeyArchTest extends HephaestusArchitectureTest {

    private static final String WORKSPACE = "The key is the workspace ID, as a number or inside a text";
    private static final String ONE_OWNER =
            "The key names one row, folder, installation or owner, and the value is about it";
    private static final String INSTANCE =
            "The value is about the instance, a provider host or credential, or a model pool";
    private static final String INSIDE_ONE_VALUE = "The map is part of one value that its holder keeps by workspace";

    private static final Map<String, List<String>> EXPLAINED = Map.of(
            WORKSPACE,
            List.of(
                    "GitHubRestRateLimitSeeder.lastAttemptByScope",
                    "GitLabRateLimitTracker.stateByScope",
                    "GitLabTokenService.validationCache",
                    "ProxyBudgetGate.headroomByWorkspace",
                    "ScopedRateLimitTracker.stateByScope",
                    "SlackMessageService.botCache",
                    "SlackRateLimitTracker.stateByWorkspace",
                    "SyncEventHub.subscribersByWorkspace",
                    "WorkspaceElevationAuditAdapter.recordedWindows"),
            ONE_OWNER,
            List.of(
                    "ConnectionActivityRecorder.lastWriteAtByConnection",
                    "EvidenceFolderLease.LOCAL",
                    "EvidenceSpool.COPIES",
                    "GitHubAppTokenService.installTokenCache",
                    "GitHubAppTokenService.installTokens",
                    "GitHubBackfillRepair.inspections",
                    "GitHubHistoricalBackfillService.consecutiveFailures",
                    "GitHubHistoricalBackfillService.repositoryCooldowns",
                    "GitLabHistoricalBackfillService.continuations",
                    "GitLabHistoricalBackfillService.repositoryCooldowns",
                    "JobEvidenceFiles.rebuilds",
                    "MentorReviewRunner$Slots.owners",
                    "SyncJobService.activeHandles",
                    "SyncJobService.unsettled"),
            INSTANCE,
            List.of(
                    "ActionExecutor.adapters",
                    "ActivityEventService.eventTypeTimers",
                    "AuthSecurityConfig",
                    "CacheConfig",
                    "ContributorService.getGlobalContributors",
                    "IntegrationPoisonHandler.poisonCounters",
                    "IntegrationPoisonHandler.retryCounters",
                    "LlmCallPermits.admissions",
                    "LlmPoolMeters.pools",
                    "LoginProviderClientRegistrationRepository.cache",
                    "MigrationLock.held",
                    "OidcDiscovery.results",
                    "OutlineRateLimitTracker.stateByScope",
                    "PersonDataErasureWaitMetrics.samples",
                    "ProviderGraphQlThrottle.deadlines",
                    "ProviderResourceRepairMetrics.samples",
                    "RevocationAwareJwtDecoder.cache",
                    "ReviewPoolAdmission.held",
                    "ReviewPoolAdmission.startingAge",
                    "SandboxGatewaySourceLimitFilter.buckets",
                    "SilentModeGraphQlInterceptor.operationsByDocument",
                    "ThrownTypeFirstExceptionResolver.controllers",
                    "WebhookPayloadSizeFilter.rejectionCounters",
                    "WorkspaceStatementInspector.decisionCache"),
            INSIDE_ONE_VALUE,
            List.of("ScmGitTree$Inventory.composed", "ScmGitTree$Inventory.contexts", "ScmGitTree$Inventory.paths"));

    @Test
    void shouldNameTheWorkspaceInTheKeyOfEachSharedStore() {
        assertThat(classes.stream().flatMap(SharedStoreKeyArchTest::withoutAnOwnerInTheKey))
                .as("Put the workspace in the key of a new store: a record with a workspaceId. If another key is right,"
                        + " add the store to EXPLAINED under its reason. Remove an entry whose store is gone.")
                .containsExactlyInAnyOrderElementsOf(
                        EXPLAINED.values().stream().flatMap(Collection::stream).toList());
    }

    @Test
    void shouldRefuseAStoreWhoseKeyNamesNoOwner() {
        assertThat(Stream.of(NamesNoOwner.class, KeepsItsCacheInALambda.class)
                        .map(classesWithTests::get)
                        .flatMap(SharedStoreKeyArchTest::withoutAnOwnerInTheKey))
                .containsExactlyInAnyOrder(
                        "SharedStoreKeyArchTest$NamesNoOwner.bySlug",
                        "SharedStoreKeyArchTest$NamesNoOwner.byItem",
                        "SharedStoreKeyArchTest$NamesNoOwner.byName",
                        "SharedStoreKeyArchTest$NamesNoOwner.raw",
                        "SharedStoreKeyArchTest$NamesNoOwner.title",
                        "SharedStoreKeyArchTest$KeepsItsCacheInALambda");
    }

    @Test
    void shouldAcceptAStoreWhoseKeyNamesTheWorkspace() {
        assertThat(withoutAnOwnerInTheKey(classesWithTests.get(NamesTheOwner.class)))
                .isEmpty();
    }

    /** The stores of a class whose key type names no owner, and the class itself when it keeps a cache in no field. */
    private static Stream<String> withoutAnOwnerInTheKey(JavaClass type) {
        String name = type.getName().substring(type.getPackageName().length() + 1);
        boolean createsCache = type.getMethodCallsFromSelf().stream()
                .anyMatch(call -> call.getTargetOwner().isEquivalentTo(Caffeine.class)
                        && call.getName().equals("newBuilder"));
        boolean createsStore = createsCache
                || type.getConstructorCallsFromSelf().stream()
                        .anyMatch(call -> call.getTargetOwner().isEquivalentTo(ConcurrentHashMap.class));
        List<JavaField> stores = type.getFields().stream()
                .filter(field -> isCache(field.getRawType())
                        || (createsStore && field.getRawType().isAssignableTo(Map.class)))
                .toList();
        return Stream.of(
                        stores.stream()
                                .filter(field -> !namesAnOwner(field))
                                .map(field -> name + "." + field.getName()),
                        type.getMethods().stream()
                                .filter(method -> method.isAnnotatedWith(Cacheable.class))
                                .map(JavaMethod::getName)
                                .map(method -> name + "." + method),
                        createsCache && stores.isEmpty() ? Stream.of(name) : Stream.<String>empty())
                .flatMap(found -> found);
    }

    private static boolean isCache(JavaClass type) {
        return type.isAssignableTo(Cache.class)
                || type.isAssignableTo(AsyncCache.class)
                || type.isAssignableTo(org.springframework.cache.Cache.class);
    }

    private static boolean namesAnOwner(JavaField store) {
        return store.getType() instanceof JavaParameterizedType parameterized
                && namesAnOwner(parameterized.getActualTypeArguments().getFirst());
    }

    private static boolean namesAnOwner(JavaType key) {
        JavaClass type = key.toErasure();
        return type.isEquivalentTo(UUID.class)
                || (type.isRecord()
                        && type.getFields().stream()
                                .filter(component -> !component.getModifiers().contains(JavaModifier.STATIC))
                                .anyMatch(component -> component.getName().equals("workspaceId")
                                        || (component.getRawType().isRecord() && namesAnOwner(component.getType()))));
    }

    private record ItemKey(long itemId, String version) {}

    private record WorkspaceKey(long workspaceId, long itemId) {}

    private record VersionKey(WorkspaceKey item, String version) {}

    @SuppressWarnings({"rawtypes", "unused"})
    private static final class NamesNoOwner {
        private final Cache<String, String> bySlug = Caffeine.newBuilder().build();
        private final AsyncCache<ItemKey, String> byItem = Caffeine.newBuilder().buildAsync();
        private final Map<String, String> byName = new ConcurrentHashMap<>();
        private final Map raw = new HashMap();

        @Cacheable("titles")
        String title(long itemId) {
            return byName.getOrDefault(Long.toString(itemId), "");
        }
    }

    @SuppressWarnings("unused")
    private static final class NamesTheOwner {
        private final Cache<WorkspaceKey, String> byItem = Caffeine.newBuilder().build();
        private final Map<VersionKey, String> byVersion = new ConcurrentHashMap<>();
        private final Map<UUID, String> byRun = new ConcurrentHashMap<>();
    }

    @SuppressWarnings("unused")
    private static final class KeepsItsCacheInALambda {
        UnaryOperator<String> reader() {
            Cache<String, String> values = Caffeine.newBuilder().build();
            return key -> values.get(key, found -> found);
        }
    }
}
