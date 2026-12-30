package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaCodeUnitAccess;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimitExempt;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.connections.inbox.FailedEventReplayService;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationObserver;
import de.tum.cit.aet.hephaestus.reviews.review.schedule.ReviewBatchService;
import de.tum.cit.aet.hephaestus.reviews.review.schedule.ReviewScheduleService;
import de.tum.cit.aet.hephaestus.reviews.review.schedule.dto.UpdateReviewBatchStatusRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmRepositoryAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmWorkLookup;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.core.ResolvableType;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.client.RestClient;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/**
 * Every operation that is open to anyone, or that costs more than a read of the database, must declare its request
 * budget: {@link RateLimited} names it, {@link RateLimitExempt} says why it needs none. An operation is costly when it
 *
 * <ul>
 *   <li>answers 202, so it queues work, or answers a number that its documentation does not explain;
 *   <li>builds a file;
 *   <li>calls another system, queues a run that calls a model, stores a batch or schedule of reviews that a driver
 *       starts later, or queues a failed event again, itself or through the methods that it calls.
 * </ul>
 *
 * <p>The sandbox gateway ({@code /internal/**}) is not in scope: its own filters limit each run.
 */
class RateLimitByDefaultArchTest extends HephaestusArchitectureTest {

    /**
     * Calls into these types are not followed. The observer sends nothing outside an evaluation. The three services of
     * Work answer from its own copy of the repositories and ask a provider only for what that copy does not hold.
     */
    private static final List<Class<?>> NOT_FOLLOWED =
            List.of(EvaluationObserver.class, ScmItemService.class, ScmWorkLookup.class, ScmRepositoryAccess.class);

    /** A provider client answers these from memory: what the provider last said about its own limit. */
    private static final Set<String> REMEMBERED_LIMIT = Set.of("limitOf", "latestLimit");

    private static final Set<String> PLAIN_ANSWERS = Set.of(
            MediaType.APPLICATION_JSON_VALUE,
            MediaType.APPLICATION_PROBLEM_JSON_VALUE,
            MediaType.TEXT_PLAIN_VALUE,
            MediaType.TEXT_EVENT_STREAM_VALUE);

    @Test
    void shouldDeclareTheBudgetOfEveryOpenOrCostlyOperation() {
        assertThat(undeclared(classes)).as("""
            These operations declare neither @RateLimited nor @RateLimitExempt. Give each one the budget that fits \
            its cost, @RateLimited(RateLimit.X), or say why it needs none, @RateLimitExempt(reason = "…"). An open \
            or costly operation without a budget lets one caller spend the capacity of everyone.\
            """).isEmpty();
    }

    @Test
    void shouldDeclareABudgetOnlyWhereItActs() {
        assertThat(misplaced(classes)).isEmpty();
    }

    // The fixtures are no controllers: integration contexts scan the test tree, and would register them.

    @Test
    void shouldRefuseEachKindOfOpenOrCostlyOperationWithoutABudget() {
        JavaClasses samples = new ClassFileImporter()
                .importClasses(Undeclared.class, UndeclaredByClass.class, Provider.class, ProviderClient.class);

        assertThat(undeclared(samples))
                .hasSize(19)
                .anyMatch(found -> found.startsWith("Undeclared.openAsAProperty is open"))
                .anyMatch(found -> found.startsWith("Undeclared.acceptsByNumber answers a number"))
                .anyMatch(found -> found.startsWith("Undeclared.acceptsAsDocumented answers 202"))
                .anyMatch(found -> found.startsWith("Undeclared.writesTheAnswer builds a file"))
                .anyMatch(found -> found.startsWith("UndeclaredByClass.table builds a file"))
                .anyMatch(found -> found.startsWith("UndeclaredByClass.open is open"))
                .anyMatch(found -> found.startsWith("Undeclared.acceptsByStatus answers 202"))
                .anyMatch(found -> found.startsWith("Undeclared.resource builds a file"))
                .anyMatch(found -> found.startsWith("Undeclared.streams builds a file"))
                .anyMatch(found -> found.startsWith("Undeclared.replaysAnEvent calls")
                        && found.contains("FailedEventReplayService.replayWorkspace"))
                .anyMatch(found -> found.startsWith("Undeclared.startsReviewsLater calls")
                        && found.contains("ReviewBatchService.updateStatus"))
                .anyMatch(found -> found.startsWith("Undeclared.open is open"))
                .anyMatch(found -> found.startsWith("Undeclared.accepts answers 202"))
                .anyMatch(found -> found.startsWith("Undeclared.acceptsByAnnotation answers 202"))
                .anyMatch(found -> found.startsWith("Undeclared.table builds a file"))
                .anyMatch(found -> found.startsWith("Undeclared.bytes builds a file"))
                .anyMatch(found -> found.startsWith("Undeclared.asksThroughAnInterface calls")
                        && found.contains("ProviderClient.ask")
                        && found.contains("RestClient.get"))
                .anyMatch(found -> found.startsWith("Undeclared.asksLater calls"))
                .anyMatch(found ->
                        found.startsWith("Undeclared.startsAReview calls") && found.contains("ReviewService.request"));
    }

    @Test
    void shouldAcceptADeclaredBudgetAnExemptionAndAnOrdinaryRead() {
        JavaClasses samples =
                new ClassFileImporter().importClasses(Declared.class, Provider.class, ProviderClient.class);

        assertThat(undeclared(samples)).isEmpty();
        assertThat(misplaced(samples)).isEmpty();
    }

    @Test
    void shouldRefuseADeclarationThatDoesNothing() {
        assertThat(misplaced(new ClassFileImporter().importClasses(Misplaced.class)))
                .hasSize(4)
                .anyMatch(found -> found.startsWith("Misplaced.noReason "))
                .anyMatch(found -> found.startsWith("Misplaced.both "))
                .anyMatch(found -> found.startsWith("Misplaced.noOperation "))
                .anyMatch(found -> found.startsWith("Misplaced.ordinaryRead "));
    }

    private static List<String> undeclared(JavaClasses types) {
        Map<JavaCodeUnit, Step> costly = costlyPaths(types);
        return operations(types)
                .filter(method ->
                        !method.isAnnotatedWith(RateLimited.class) && !method.isAnnotatedWith(RateLimitExempt.class))
                .flatMap(method -> needsBudget(method, costly).map(why -> name(method) + " " + why).stream())
                .sorted()
                .toList();
    }

    private static List<String> misplaced(JavaClasses types) {
        Map<JavaCodeUnit, Step> costly = costlyPaths(types);
        List<String> found = new ArrayList<>();
        for (JavaClass type : types) {
            for (JavaMethod method : type.getMethods()) {
                boolean limited = method.isAnnotatedWith(RateLimited.class);
                boolean exempt = method.isAnnotatedWith(RateLimitExempt.class);
                if (!limited && !exempt) continue;
                if (limited && exempt) {
                    found.add(name(method) + " is limited and exempt; keep one of the two");
                } else if (!isOperation(method)) {
                    found.add(name(method) + " takes no request, so its declaration does nothing");
                } else if (exempt
                        && method.getAnnotationOfType(RateLimitExempt.class)
                                .reason()
                                .isBlank()) {
                    found.add(name(method) + " gives no reason for its exemption");
                } else if (exempt && needsBudget(method, costly).isEmpty()) {
                    found.add(name(method) + " needs no budget, so it needs no exemption");
                }
            }
        }
        return found;
    }

    private static Stream<JavaMethod> operations(JavaClasses types) {
        return types.stream()
                .flatMap(type -> type.getMethods().stream())
                .filter(method -> isOperation(method) && !isSandboxRoute(method));
    }

    private static boolean isOperation(JavaMethod method) {
        return method.isMetaAnnotatedWith(RequestMapping.class);
    }

    private static boolean isSandboxRoute(JavaMethod method) {
        return mappings(method)
                .flatMap(mapping -> Stream.of(mapping.path()))
                .anyMatch(path -> path.startsWith("/internal/"));
    }

    private static Stream<RequestMapping> mappings(JavaMethod method) {
        return Stream.of(method.getOwner().reflect(), method.reflect())
                .map(element -> AnnotatedElementUtils.findMergedAnnotation(element, RequestMapping.class))
                .filter(Objects::nonNull);
    }

    private static Optional<String> needsBudget(JavaMethod method, Map<JavaCodeUnit, Step> costly) {
        if (isOpen(method)) return Optional.of("is open to anyone");
        if (answersAccepted(method)) return Optional.of("answers 202, so it queues work");
        if (answersUnexplainedNumber(method)) {
            return Optional.of("answers a number, which can be 202, and documents no success");
        }
        if (buildsFile(method)) return Optional.of("builds a file");
        Step step = costly.get(method);
        if (step == null) return Optional.empty();
        var path = new StringBuilder("calls another system or a model:");
        for (Step at = step; at != null; at = at.next() == null ? null : costly.get(at.next())) {
            path.append("\n    -> ").append(at.next() == null ? at.call() : name(at.next()));
        }
        return Optional.of(path.toString());
    }

    /** As Spring Security reads it, the method before its class; {@link AnonymousEndpointAllowlist} holds the rest. */
    private static boolean isOpen(JavaMethod method) {
        return method.tryGetAnnotationOfType(PreAuthorize.class)
                        .or(() -> method.getOwner().tryGetAnnotationOfType(PreAuthorize.class))
                        .filter(authorization -> authorization.value().contains("permitAll"))
                        .isPresent()
                || AnonymousEndpointAllowlist.HANDLERS.contains(name(method));
    }

    private static boolean answersAccepted(JavaMethod method) {
        var status = AnnotatedElementUtils.findMergedAnnotation(method.reflect(), ResponseStatus.class);
        return (status != null && status.code() == HttpStatus.ACCEPTED)
                || documentsAnswer(method, "202")
                || method.getFieldAccesses().stream()
                        .anyMatch(access -> access.getTargetOwner().isEquivalentTo(HttpStatus.class)
                                && access.getName().equals("ACCEPTED"))
                || method.getMethodCallsFromSelf().stream()
                        .anyMatch(call -> call.getTargetOwner().isEquivalentTo(ResponseEntity.class)
                                && call.getName().equals("accepted"));
    }

    /** The class file of a call does not show its number to ArchUnit, so the documented success has to name it. */
    private static boolean answersUnexplainedNumber(JavaMethod method) {
        return !documentsAnswer(method, "2")
                && method.getMethodCallsFromSelf().stream()
                        .anyMatch(call -> call.getTargetOwner().isEquivalentTo(ResponseEntity.class)
                                && call.getName().equals("status")
                                && call.getTarget()
                                        .getRawParameterTypes()
                                        .getFirst()
                                        .isEquivalentTo(int.class));
    }

    private static boolean documentsAnswer(JavaMethod method, String code) {
        return AnnotatedElementUtils.findMergedRepeatableAnnotations(method.reflect(), ApiResponse.class).stream()
                .anyMatch(answer -> answer.responseCode().startsWith(code));
    }

    private static boolean buildsFile(JavaMethod method) {
        if (mappings(method)
                .flatMap(mapping -> Stream.of(mapping.produces()))
                .anyMatch(produced -> !PLAIN_ANSWERS.contains(produced))) {
            return true;
        }
        if (method.getMethodCallsFromSelf().stream()
                .anyMatch(call -> call.getTargetOwner().isAssignableTo(ServletResponse.class)
                        && Set.of("getOutputStream", "getWriter").contains(call.getName()))) {
            return true;
        }
        var answer = ResolvableType.forMethodReturnType(method.reflect());
        Class<?> body = (answer.resolve() == ResponseEntity.class ? answer.getGeneric() : answer).resolve(Object.class);
        return body == byte[].class
                || Resource.class.isAssignableFrom(body)
                || StreamingResponseBody.class.isAssignableFrom(body);
    }

    /** One step of a path to a costly call: the next method on it, or the costly call itself. */
    private record Step(@Nullable JavaCodeUnit next, String call) {}

    /** The shortest path to a costly call from each method that has one, found backwards from the calls. */
    private static Map<JavaCodeUnit, Step> costlyPaths(JavaClasses types) {
        Map<JavaCodeUnit, Step> paths = new HashMap<>();
        Map<JavaCodeUnit, List<JavaCodeUnit>> callers = new HashMap<>();
        Map<String, List<JavaCodeUnit>> targets = new HashMap<>();
        var pending = new ArrayDeque<JavaCodeUnit>();
        for (JavaClass type : types) {
            for (JavaCodeUnit unit : type.getCodeUnits()) {
                for (JavaCodeUnitAccess<?> call : calls(unit)) {
                    JavaClass owner = call.getTargetOwner();
                    if (isCostly(owner, call.getName())) {
                        var step = new Step(null, owner.getSimpleName() + "." + call.getName());
                        if (paths.putIfAbsent(unit, step) == null) pending.add(unit);
                    } else if (owner.getName().startsWith(BASE_PACKAGE)) {
                        String called = call.getTarget().getFullName();
                        for (JavaCodeUnit target : targets.computeIfAbsent(called, ignored -> targets(call))) {
                            callers.computeIfAbsent(target, ignored -> new ArrayList<>())
                                    .add(unit);
                        }
                    }
                }
            }
        }
        while (!pending.isEmpty()) {
            JavaCodeUnit reached = pending.poll();
            for (JavaCodeUnit caller : callers.getOrDefault(reached, List.of())) {
                if (paths.putIfAbsent(caller, new Step(reached, name(reached))) == null) pending.add(caller);
            }
        }
        return paths;
    }

    private static List<JavaCodeUnitAccess<?>> calls(JavaCodeUnit unit) {
        List<JavaCodeUnitAccess<?>> calls = new ArrayList<>(unit.getCallsFromSelf());
        calls.addAll(unit.getCodeUnitReferencesFromSelf());
        calls.removeIf(call -> REMEMBERED_LIMIT.contains(call.getName())
                && RemoteCallTransactionArchTest.isRemote(call.getTargetOwner().getName(), call.getName()));
        return calls;
    }

    /** The method that the call names, and each method that overrides it, outside {@link #NOT_FOLLOWED}. */
    private static List<JavaCodeUnit> targets(JavaCodeUnitAccess<?> call) {
        var target = call.getTarget();
        List<JavaCodeUnit> targets = new ArrayList<>();
        target.resolveMember().ifPresent(targets::add);
        String[] parameters =
                target.getRawParameterTypes().stream().map(JavaClass::getName).toArray(String[]::new);
        for (JavaClass subclass : call.getTargetOwner().getAllSubclasses()) {
            subclass.tryGetMethod(target.getName(), parameters).ifPresent(targets::add);
        }
        targets.removeIf(found -> NOT_FOLLOWED.stream().anyMatch(found.getOwner()::isAssignableTo));
        return targets;
    }

    private static boolean isCostly(JavaClass owner, String method) {
        if (RemoteCallTransactionArchTest.isRemote(owner.getName(), method)) return true;
        if (owner.isEquivalentTo(ReviewService.class)) return method.equals("request");
        if (owner.isEquivalentTo(ReviewBatchService.class))
            return Set.of("create", "updateStatus").contains(method);
        if (owner.isEquivalentTo(ReviewScheduleService.class)) {
            return Set.of("create", "replace", "enabled").contains(method);
        }
        if (owner.isEquivalentTo(FailedEventReplayService.class)) return method.startsWith("replay");
        return owner.isEquivalentTo(AgentRuns.class)
                && (method.startsWith("enqueue") || method.startsWith("continue") || method.equals("resume"));
    }

    private static String name(JavaCodeUnit unit) {
        return unit.getOwner().getSimpleName() + "." + unit.getName();
    }

    interface Provider {
        String ask();
    }

    static final class ProviderClient implements Provider {
        private final RestClient client;

        ProviderClient(RestClient client) {
            this.client = client;
        }

        @Override
        public String ask() {
            return String.valueOf(client.get());
        }
    }

    @RequestMapping(produces = "text/csv")
    @PreAuthorize("permitAll()")
    static final class UndeclaredByClass {
        @GetMapping("/table-by-class")
        @PreAuthorize("isAuthenticated()")
        public String table() {
            return "";
        }

        @GetMapping(value = "/open-by-class", produces = MediaType.APPLICATION_JSON_VALUE)
        public String open() {
            return "";
        }
    }

    static final class Undeclared {
        private final Provider provider;
        private final ReviewService reviews;
        private final ReviewBatchService batches;
        private final FailedEventReplayService replays;

        Undeclared(
                Provider provider,
                ReviewService reviews,
                ReviewBatchService batches,
                FailedEventReplayService replays) {
            this.provider = provider;
            this.reviews = reviews;
            this.batches = batches;
            this.replays = replays;
        }

        @GetMapping("/open")
        @PreAuthorize("permitAll()")
        public String open() {
            return "";
        }

        @PostMapping("/accepts")
        public ResponseEntity<Void> accepts() {
            return ResponseEntity.accepted().build();
        }

        @PostMapping("/accepts-by-annotation")
        @ResponseStatus(HttpStatus.ACCEPTED)
        public void acceptsByAnnotation() {}

        @GetMapping(value = "/table", produces = "text/csv")
        public String table() {
            return "";
        }

        @GetMapping("/bytes")
        public ResponseEntity<byte[]> bytes() {
            return ResponseEntity.ok(new byte[0]);
        }

        @GetMapping("/asks-through-an-interface")
        public String asksThroughAnInterface() {
            return provider.ask();
        }

        @GetMapping("/asks-later")
        public Optional<String> asksLater() {
            return Optional.of(provider).map(Provider::ask);
        }

        @PostMapping("/starts-a-review")
        public void startsAReview(ReviewRequest request) {
            reviews.request(request);
        }

        @PatchMapping("/starts-reviews-later")
        public void startsReviewsLater(
                WorkspaceContext workspace, UUID batch, UpdateReviewBatchStatusRequestDTO input) {
            batches.updateStatus(workspace, batch, input, null);
        }

        @PostMapping("/replays-an-event")
        public void replaysAnEvent() {
            replays.replayWorkspace(1L, 2L, 3L);
        }

        @PostMapping("/accepts-by-status")
        public ResponseEntity<Void> acceptsByStatus() {
            return ResponseEntity.status(HttpStatus.ACCEPTED).build();
        }

        @GetMapping("/resource")
        public Resource resource() {
            return new ByteArrayResource(new byte[0]);
        }

        @GetMapping("/streams")
        public ResponseEntity<StreamingResponseBody> streams() {
            return ResponseEntity.ok(output -> {});
        }

        @GetMapping("/open-as-a-property")
        @PreAuthorize("permitAll")
        public String openAsAProperty() {
            return "";
        }

        @PostMapping("/accepts-by-number")
        public ResponseEntity<Void> acceptsByNumber() {
            return ResponseEntity.status(202).build();
        }

        @PostMapping("/accepts-as-documented")
        @ApiResponse(responseCode = "202", description = "Accepted")
        public ResponseEntity<Void> acceptsAsDocumented() {
            return ResponseEntity.status(202).build();
        }

        @GetMapping("/writes-the-answer")
        public void writesTheAnswer(HttpServletResponse response) throws IOException {
            response.getWriter().write("");
        }

        @PostMapping("/internal/agent/asks")
        public String sandboxRoute() {
            return provider.ask();
        }
    }

    static final class Declared {
        private final Provider provider;
        private final GitLabCalls gitlab;

        Declared(Provider provider, GitLabCalls gitlab) {
            this.provider = provider;
            this.gitlab = gitlab;
        }

        @GetMapping("/remembered-limit")
        public boolean rememberedLimit() {
            return gitlab.limitOf(1).isPresent();
        }

        @RateLimited(RateLimit.PROVIDER_CALL)
        @GetMapping("/asks")
        public String asks() {
            return provider.ask();
        }

        @RateLimitExempt(reason = "answers a document from memory")
        @GetMapping("/open")
        @PreAuthorize("permitAll()")
        public String open() {
            return "";
        }

        @GetMapping("/ordinary-read")
        public String ordinaryRead() {
            return "";
        }
    }

    static final class Misplaced {
        @RateLimited(RateLimit.OPEN_REQUEST)
        @RateLimitExempt(reason = "answers a document from memory")
        @GetMapping("/both")
        @PreAuthorize("permitAll()")
        public String both() {
            return "";
        }

        @RateLimitExempt(reason = " ")
        @GetMapping("/no-reason")
        @PreAuthorize("permitAll()")
        public String noReason() {
            return "";
        }

        @RateLimited(RateLimit.OPEN_REQUEST)
        public String noOperation() {
            return "";
        }

        @RateLimitExempt(reason = "answers a document from memory")
        @GetMapping("/ordinary-read")
        public String ordinaryRead() {
            return "";
        }
    }
}
