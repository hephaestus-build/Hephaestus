package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaCodeUnitAccess;
import com.tngtech.archunit.core.domain.JavaFieldAccess;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.export.AccountExport;
import de.tum.cit.aet.hephaestus.accounts.privacy.export.AccountExportRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.export.AccountExportWriter;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonOwned;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import jakarta.persistence.Table;
import jakarta.persistence.criteria.CriteriaDelete;
import jakarta.persistence.criteria.CriteriaUpdate;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.data.repository.Repository;

/**
 * The HTTP command and the durable worker can add export data only through the writer.
 * AccountExportDurabilityIntegrationTest covers the lock order and transaction rollback (#5088).
 */
class AccountOwnedWriteAdmissionArchitectureTest extends HephaestusArchitectureTest {
    private static final Set<JavaCodeUnit> EXPORT_ENTITY_MUTATORS =
            classes.get(AccountExport.class).getFieldAccessesFromSelf().stream()
                    .filter(access -> access.getAccessType() == JavaFieldAccess.AccessType.SET)
                    .filter(access -> access.getTargetOwner().isEquivalentTo(AccountExport.class))
                    .map(JavaFieldAccess::getOrigin)
                    .collect(Collectors.toUnmodifiableSet());
    private static final String EXPORT_TABLE = "account_export";
    private static final Set<String> NON_WRITING_REPOSITORY_METHODS = Set.of(
            "findByIdAndAccountId", "findStatus", "tryLockGeneration", "existsByAccountIdAndStatusIn", "lockSources");

    private static final Pattern EXPORT_DML = Pattern.compile(
            "\\b(?:insert into|update|merge into|delete from|truncate(?: table)?) (?:only )?"
                    + "(?:\"?public\"?\\s*\\.\\s*)?\"?(?:account_export|AccountExport)\"?(?![\\w$])",
            Pattern.CASE_INSENSITIVE);
    private static final Path PRODUCTION_SOURCES = Path.of("src/main/java");
    private static final String ERASURE_REPOSITORY =
            "de.tum.cit.aet.hephaestus.accounts.privacy.auth.AccountErasureRepository";

    @Test
    void shouldEnforceAdmissionForEveryEnrolledAccountOwnedStore() throws IOException {
        var tables = classes.stream()
                .filter(type -> type.isAnnotatedWith(PersonOwned.class))
                .map(type -> type.getAnnotationOfType(Table.class).name())
                .toList();
        assertThat(tables)
                .as("Enroll each @PersonOwned store in this rule when it enters the person data inventory")
                .containsExactlyInAnyOrder(
                        EXPORT_TABLE,
                        "plan_goal",
                        "feedback_preference",
                        "own_note",
                        "notification_subscription",
                        "evaluation_case",
                        "workflow_conversation",
                        "captured_version",
                        "plan_step");
        assertThat(PersonalDataInventoryArchTest.storesByCatalog().values().stream()
                        .flatMap(List::stream))
                .contains(EXPORT_TABLE, "notification_subscription")
                .doesNotContain("plan_goal", "feedback_preference", "own_note", "plan_step");
    }

    @Test
    void shouldBindCaseWritesToTheAccountAndCopyFence() {
        var holds = classes.get("de.tum.cit.aet.hephaestus.reviews.runs.CaseHold");
        var hold = holds.getMethods().stream()
                .filter(method -> method.getName().equals("hold"))
                .findFirst()
                .orElseThrow();
        var workspace = holds.getMethod("holdWorkspace", long.class, long.class);
        holdsAccountFor(Removals.AccountWrite.RECORD, Stream.of(workspace));
        assertThat(workspace.getMethodCallsFromSelf())
                .extracting(call -> call.getName())
                .contains("tryShareContext");
        assertThat(hold.getMethodCallsFromSelf())
                .extracting(call -> call.getName())
                .contains("fromPrincipal", "holdForCapture", "holdWorkspace");
        // The caller takes the account from the act. This hold then binds the workspace.
        assertThat(holds.getMethod("trial", long.class, long.class).getMethodCallsFromSelf())
                .extracting(call -> call.getName())
                .contains("holdForCapture", "ofWorkspaceJob", "holdWorkspace");
        Map.of(
                        "CaseSaving",
                        List.of("save"),
                        "SavedCasesService",
                        List.of("editNote", "delete"),
                        "CalibrationTrials",
                        List.of("start"),
                        "TrialReviewsService",
                        List.of("cancelSaved"))
                .forEach((type, writes) -> writes.forEach(write -> assertThat(classes
                                .get("de.tum.cit.aet.hephaestus."
                                        + (Set.of("CalibrationTrials", "TrialReviewsService")
                                                        .contains(type)
                                                ? "reviews.runs."
                                                : "evaluation.cases.")
                                        + type)
                                .getMethods()
                                .stream()
                                .filter(m -> m.getName().equals(write))
                                .flatMap(m -> m.getMethodCallsFromSelf().stream()))
                        .as("%s.%s", type, write)
                        .anyMatch(call -> call.getTargetOwner().equals(holds)
                                && call.getName()
                                        .equals(
                                                Set.of("CalibrationTrials", "TrialReviewsService")
                                                                .contains(type)
                                                        ? "trial"
                                                        : "hold"))));
    }

    /** A capture binds its owner from the principal and locks the account's record before it stores or deletes. */
    @Test
    void shouldAdmitCaptureWritesUnderTheAccountLifecycleFence() {
        String repository = "de.tum.cit.aet.hephaestus.context.evidence.submission.capture.CapturedWorkRepository";
        var captures = classes.get("de.tum.cit.aet.hephaestus.context.evidence.submission.capture.CapturedWorkService");
        var members = classes.get("de.tum.cit.aet.hephaestus.context.evidence.submission.capture.CapturingMembers");
        assertThat(classes.stream()
                        .flatMap(type -> type.getMethodCallsFromSelf().stream())
                        .filter(call -> call.getTargetOwner().getName().equals(repository))
                        .filter(call -> call.getName().startsWith("insert")
                                || call.getName().startsWith("delete"))
                        .map(call -> call.getOriginOwner().getName())
                        .distinct())
                .as("Store and delete a capture through CapturedWorkService")
                .containsExactly(captures.getName());
        for (var admission : List.of(
                members.getMethod("hold", PersonAct.class, long.class),
                captures.getMethod("delete", PersonAct.class, UUID.class))) {
            holdsAccountFor(Removals.AccountWrite.RECORD_UPDATE, Stream.of(admission));
            assertThat(admission.getMethodCallsFromSelf())
                    .as(admission.getFullName())
                    .anyMatch(call -> call.getTargetOwner().isEquivalentTo(OwnerScope.class)
                            && call.getName().equals("fromPrincipal"));
        }
        assertThat(captures.getMethods().stream()
                        .filter(method -> method.getName().equals("submit"))
                        .flatMap(method -> method.getMethodCallsFromSelf().stream()))
                .anyMatch(call ->
                        call.getTargetOwner().equals(members) && call.getName().equals("hold"));
    }

    @Test
    void shouldAdmitProfileWritesUnderTheAccountLifecycleFence() {
        holdsAccountInEachWrite("de.tum.cit.aet.hephaestus.profile.Profiles", 7);
    }

    @Test
    void shouldAdmitGoalWritesUnderTheAccountLifecycleFence() {
        holdsAccountInEachWrite("de.tum.cit.aet.hephaestus.plans.goals.Goals", 4);
    }

    /** Each public write takes the fence of the account: from the principal, or from the account of a session. */
    private void holdsAccountInEachWrite(String service, int writes) {
        var type = classes.get(service);
        holdsAccountFor(Removals.AccountWrite.RECORD, Stream.of(type.getMethod("lock", long.class)));
        assertThat(type.getMethod("lockOwn").getMethodCallsFromSelf())
                .anyMatch(call -> call.getTargetOwner().isEquivalentTo(OwnerScope.class)
                        && call.getName().equals("fromPrincipal"))
                .anyMatch(call -> call.getName().equals("lock"));
        var writers = type.getMethods().stream()
                .filter(method -> method.getModifiers().contains(JavaModifier.PUBLIC))
                .filter(method -> method.getName().matches("(add|save|remove).*"))
                .toList();
        assertThat(writers).hasSize(writes);
        for (var writer : writers) {
            String fence = writer.getName().endsWith("FromSession") ? "lock" : "lockOwn";
            assertThat(writer.getMethodCallsFromSelf())
                    .as(writer.getFullName())
                    .anyMatch(call -> call.getName().equals(fence));
        }
    }

    /**
     * One method writes a person's own change to a step. It binds the owner and holds the account for a record. Only the
     * erasure of the account deletes past it.
     */
    @Test
    void shouldAdmitOwnStepWritesUnderTheAccountLifecycleFence() {
        String repository = "de.tum.cit.aet.hephaestus.plans.steps.PlanStepRepository";
        var ownPrograms = classes.get("de.tum.cit.aet.hephaestus.plans.steps.OwnPrograms");
        var writes = classes.stream()
                .flatMap(type -> type.getMethodCallsFromSelf().stream())
                .filter(call -> call.getTargetOwner().getName().equals(repository))
                .filter(call -> !call.getName().startsWith("find"))
                .toList();
        assertThat(writes.stream().filter(call -> call.getName().equals("deleteAllOf")))
                .as("Delete all changes of a person only in their erasure")
                .singleElement()
                .satisfies(call -> assertThat(call.getOriginOwner().isAssignableTo(DataOwner.class))
                        .isTrue());
        var writers = writes.stream()
                .filter(call -> !call.getName().equals("deleteAllOf"))
                .map(call -> call.getOrigin())
                .distinct()
                .toList();
        assertThat(writers)
                .as("Write an own change through OwnPrograms.setStep")
                .singleElement()
                .satisfies(writer -> {
                    assertThat(writer.getOwner()).isEqualTo(ownPrograms);
                    assertThat(writer.getName()).isEqualTo("setStep");
                    assertThat(writer.getMethodCallsFromSelf())
                            .anyMatch(call -> call.getTargetOwner().isEquivalentTo(OwnerScope.class)
                                    && call.getName().equals("ofJob"));
                });
        holdsAccountFor(
                Removals.AccountWrite.RECORD,
                ownPrograms.getMethods().stream()
                        .filter(method -> method.getName().equals("setStep")));
    }

    /** The methods hold the account, and {@code kind} is the only kind of write that they name. */
    private static void holdsAccountFor(Removals.AccountWrite kind, Stream<JavaMethod> methods) {
        assertThat(methods.filter(method -> method.getMethodCallsFromSelf().stream()
                        .anyMatch(call -> call.getTargetOwner().isAssignableTo(Removals.class)
                                && call.getName().equals("holdForAccount"))))
                .isNotEmpty()
                .allSatisfy(method -> assertThat(method.getFieldAccesses().stream()
                                .filter(access -> access.getTargetOwner().isEquivalentTo(Removals.AccountWrite.class))
                                .map(JavaFieldAccess::getName)
                                .distinct())
                        .as(method.getFullName())
                        .containsExactly(kind.name()));
    }

    @Test
    void shouldKeepExportWritesBehindLifecycleAdmission() {
        assertThat(classes.stream()
                        .filter(type -> type.isAssignableTo(Repository.class))
                        .filter(AccountOwnedWriteAdmissionArchitectureTest::referencesExport))
                .as("Use the guarded export writer instead of adding another export repository")
                .containsExactly(classes.get(AccountExportRepository.class));

        assertThat(unadmittedExportAccesses(classes.stream()))
                .as("Use AccountExportWriter for persistent export writes")
                .isEmpty();

        JavaClass writer = classes.get(AccountExportWriter.class);
        assertThat(writer.getMethod("createPending", long.class).getMethodCallsFromSelf())
                .anyMatch(call ->
                        call.getTargetOwner().equals(writer) && call.getName().equals("admit"));
        assertThat(writer.getMethod("finish", Long.class, Long.class, Supplier.class, String.class)
                        .getMethodCallsFromSelf())
                .anyMatch(call ->
                        call.getTargetOwner().equals(writer) && call.getName().equals("admit"));
        assertThat(writer.getMethod("admit", long.class).getMethodCallsFromSelf())
                .anyMatch(call -> call.getTargetOwner().isEquivalentTo(AccountRepository.class)
                        && call.getName().equals("lockStatusForShare"));
    }

    private static boolean referencesExport(JavaClass type) {
        return type.getDirectDependenciesFromSelf().stream()
                .anyMatch(dependency -> dependency.getTargetClass().isEquivalentTo(AccountExport.class));
    }

    private static Stream<String> unadmittedExportAccesses(Stream<JavaClass> types) {
        return types.flatMap(type -> type.getCodeUnitAccessesFromSelf().stream())
                .filter(access -> !allowedExportAccess(access))
                .map(JavaCodeUnitAccess::getDescription);
    }

    private static boolean allowedExportAccess(JavaCodeUnitAccess<?> access) {
        boolean repository = access.getTargetOwner().isAssignableTo(AccountExportRepository.class);
        boolean entity = access.getTargetOwner().isAssignableTo(AccountExport.class);
        var target = access.getTarget();
        // A class that names the export entity may build or execute a bulk mutation only at admission.
        boolean criteria = (isBulkCriteria(access.getTargetOwner())
                        || isBulkCriteria(target.getRawReturnType())
                        || target.getRawParameterTypes().stream()
                                .anyMatch(AccountOwnedWriteAdmissionArchitectureTest::isBulkCriteria))
                && referencesExport(access.getOriginOwner());
        if (!repository && !entity && !criteria) {
            return true;
        }
        var writer = classes.get(AccountExportWriter.class);
        var origin = access.getOrigin();
        boolean create = origin.equals(writer.getMethod("createPending", long.class));
        boolean finish =
                origin.equals(writer.getMethod("finish", Long.class, Long.class, Supplier.class, String.class));
        boolean fail = origin.equals(writer.getMethod("fail", AccountExport.class, String.class));
        String operation = access.getName();

        if (criteria) {
            return create || finish;
        }
        if (repository) {
            return switch (operation) {
                case "saveAndFlush" -> create;
                case "lockByIdAndAccountId" -> finish;
                case "save" -> finish || fail;
                case "lockSourceChange", "expireReadyForOwner" ->
                    origin.equals(writer.getMethod("changed", long.class));
                case "expireReadyThatNobodyHolds" -> origin.equals(writer.getMethod("withdrawReady", long.class));
                // Retention only expires existing rows and clears their payloads.
                case "expireReadyBefore" -> true;
                default -> NON_WRITING_REPOSITORY_METHODS.contains(operation);
            };
        }
        return switch (operation) {
            case "<init>" -> create;
            case "markFailed" -> fail; // Clears data from the locked row.
            // JPA can flush a changed managed entity, even without a repository save.
            default ->
                finish || access.getTarget().resolveMember().stream().noneMatch(EXPORT_ENTITY_MUTATORS::contains);
        };
    }

    private static boolean isBulkCriteria(JavaClass type) {
        return type.isAssignableTo(CriteriaUpdate.class) || type.isAssignableTo(CriteriaDelete.class);
    }

    @Test
    void shouldRejectExportCriteriaMutations() {
        var fixture = classesWithTests.get(AccountOwnedWriteAdmissionFixtures.CriteriaWrites.class);
        assertThat(unadmittedExportAccesses(Stream.of(fixture)))
                .anySatisfy(detail -> assertThat(detail).contains("rewritePayload", "createCriteriaUpdate"))
                .anySatisfy(detail -> assertThat(detail).contains("rewritePayload", "createQuery"))
                .anySatisfy(detail -> assertThat(detail).contains("deleteExports", "createCriteriaDelete"))
                .anySatisfy(detail -> assertThat(detail).contains("deleteExports", "createQuery"))
                .noneSatisfy(detail -> assertThat(detail).contains("readExports"));
    }

    @Test
    void shouldReserveDirectExportDmlForErasureAndSourceExpiry() throws IOException {
        var erasure = classes.get(ERASURE_REPOSITORY).getMethod("deleteExports", Long.class);
        assertThat(exportDml(SourceSql.annotationSql(erasure, false)))
                .as("Account erasure may delete exports after locking their account")
                .containsExactly(
                        "WITH locked AS MATERIALIZED ( SELECT id FROM account_export WHERE account_id = :accountId"
                                + " ORDER BY id FOR UPDATE ) DELETE FROM account_export WHERE id IN (SELECT id FROM locked)");
        var expiry = classes.get(AccountExportRepository.class).getMethod("expireReadyForOwner", long.class);
        assertThat(SourceSql.annotationQueries(expiry, true))
                .as("A source change may only expire the owner's ready exports and clear their payload")
                .singleElement()
                .asString()
                .isEqualToNormalizingWhitespace(
                        "WITH locked AS MATERIALIZED ( SELECT id FROM account_export WHERE account_id = :accountId"
                                + " AND status = 'READY' ORDER BY id FOR UPDATE ) UPDATE account_export SET status = 'EXPIRED',"
                                + " payload = NULL WHERE id IN (SELECT id FROM locked)");
        var withdrawal = classes.get(AccountExportRepository.class).getMethod("expireReadyThatNobodyHolds", long.class);
        assertThat(SourceSql.annotationQueries(withdrawal, true))
                .as("A withdrawal does the same, and waits for nobody")
                .singleElement()
                .asString()
                .isEqualToNormalizingWhitespace(
                        "WITH locked AS MATERIALIZED ( SELECT id FROM account_export WHERE account_id = :accountId"
                                + " AND status = 'READY' ORDER BY id FOR UPDATE SKIP LOCKED ) UPDATE account_export"
                                + " SET status = 'EXPIRED', payload = NULL WHERE id IN (SELECT id FROM locked)");
        assertThat(exportQueryViolations(classes.stream()
                        .flatMap(type -> type.getMethods().stream())
                        .filter(method -> !Set.of(erasure, expiry, withdrawal).contains(method))))
                .as("Use AccountExportWriter for modifying queries on exports")
                .isEmpty();

        try (var files = Files.walk(PRODUCTION_SOURCES)) {
            for (Path file :
                    files.filter(path -> path.toString().endsWith(".java")).toList()) {
                var inSource = SourceSql.statements(SourceSql.withoutQueryAnnotations(Files.readString(file)));
                assertThat(exportDml(inSource))
                        .as("Direct export DML in %s", file)
                        .isEmpty();
            }
        }
    }

    @Test
    void shouldRejectCompiledExportQueriesAssembledFromConstants() throws IOException {
        var fixture = classesWithTests.get(AccountOwnedWriteAdmissionFixtures.ConstantQueries.class);
        var source = Path.of("src/test/java")
                .resolve(AccountOwnedWriteAdmissionFixtures.class.getName().replace('.', '/') + ".java");
        assertThat(exportDml(SourceSql.statements(Files.readString(source))))
                .as("The old source-only scan misses all three statements")
                .isEmpty();
        String method = fixture.getName() + ".";
        assertThat(exportQueryViolations(fixture.getMethods().stream()))
                .containsExactlyInAnyOrder(
                        method + "nativeUpdate() runs UPDATE account_export SET payload = NULL",
                        method + "nativeDelete() runs DELETE FROM account_export",
                        method + "jpqlUpdate(java.lang.String) runs UPDATE AccountExport e SET e.status = :status");
    }

    private static Stream<String> exportQueryViolations(Stream<JavaMethod> methods) {
        return methods.flatMap(method -> exportDml(SourceSql.annotationSql(method, false)).stream()
                .map(sql -> method.getFullName() + " runs " + sql));
    }

    private static List<String> exportDml(List<String> statements) {
        return statements.stream().filter(sql -> EXPORT_DML.matcher(sql).find()).toList();
    }
}
