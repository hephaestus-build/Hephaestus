package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.belongToAnyOf;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.equivalentTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.INTEGRATION_CODE;
import static de.tum.cit.aet.hephaestus.architecture.AssessmentQueryArchitectureTest.CONSUMER;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaCodeUnitAccess;
import com.tngtech.archunit.core.domain.JavaFieldAccess.AccessType;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.AccessParameters;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.mentoring.AssessmentReadFixture;
import de.tum.cit.aet.hephaestus.mentoring.SealedRowsOutsideBoardFixture;
import de.tum.cit.aet.hephaestus.mentoring.conversations.AssessmentSqlFixture;
import de.tum.cit.aet.hephaestus.mentoring.conversations.board.BoardPost;
import de.tum.cit.aet.hephaestus.mentoring.conversations.review.board.HistoryRowsFixture;
import de.tum.cit.aet.hephaestus.mentoring.conversations.review.board.SealedRowsFixture;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingWords;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckEvidenceQuery;
import de.tum.cit.aet.hephaestus.reviews.findings.spi.AdmittedCheckSnapshot;
import de.tum.cit.aet.hephaestus.reviews.findings.spi.AdmittedProblemSnapshot;
import de.tum.cit.aet.hephaestus.reviews.findings.spi.CheckHistoryEntry;
import de.tum.cit.aet.hephaestus.reviews.findings.spi.CheckHistoryQuery;
import de.tum.cit.aet.hephaestus.reviews.review.spi.RawCheckAccess;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewAssignmentQueryService;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.SealedReviewReads;
import jakarta.persistence.Entity;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.RepositoryDefinition;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import tools.jackson.databind.JsonNode;

class AssessmentBoundaryArchitectureTest extends HephaestusArchitectureTest {
    // The contract names Findings, their people and what became of them. Only FindingWords carries what a Finding says.
    private static final DescribedPredicate<JavaClass> STORAGE = resideInAnyPackage(
                    "..reviews.[checks|review|evidence|history]",
                    "..reviews.evidence.dto..",
                    "..reviews.checks.[acrossworkspace|dto|history|trend]..",
                    "..reviews.*.checks..",
                    "..reviews.*.reviewoutput..",
                    "..evaluation.traces.dto..",
                    "..reviews.findings",
                    "..reviews.findings.dto..",
                    "..reviews.disputes",
                    "..reviews.disputes.dto..")
            .or(equivalentTo(FindingWords.class));
    private static final DescribedPredicate<JavaClass> MARKED_RAW = DescribedPredicate.describe(
            "marked as raw check access", type -> type.isAnnotatedWith(RawCheckAccess.class));
    static final DescribedPredicate<JavaClass> DIRECT_RAW_READER = oncePerClass(DescribedPredicate.describe(
            "a direct reader of raw checks", AssessmentBoundaryArchitectureTest::readsDirectly));
    private static final DescribedPredicate<JavaClass> RAW_ACCESS =
            oncePerClass(DIRECT_RAW_READER.or(DescribedPredicate.describe(
                    "raw check data or an indirect reader of it",
                    type -> carriesRawData(type, new HashSet<>())
                            || (type.getPackageName().startsWith(BASE_PACKAGE + ".")
                                    && (returnsRawData(type)
                                            || type.getAllMethods().stream()
                                                    .anyMatch(method -> readsRawQuery(method, type))
                                            || callsRawQuery(type))))));
    // SealedReviewReads exists for the board seal alone. It returns only the rows of a board review, which name no
    // person. Its one caller gives them to the shared session of the board and stores what the session writes.
    private static final DescribedPredicate<JavaClass> BOARD_SEAL_CALLER =
            named(".mentoring.sessions.BoardFeedbackDesk");
    private static final DescribedPredicate<JavaClass> BOARD_SEAL =
            resideInAnyPackage("..mentoring.conversations.review.board..");
    private static final DescribedPredicate<JavaClass> SEALED_BOARD_ROWS = equivalentTo(SealedReviewReads.class)
            .or(equivalentTo(SealedReviewReads.SealedBoardCheck.class))
            .or(equivalentTo(SealedReviewReads.PreviousBoardReview.class))
            .or(equivalentTo(AdmittedCheckSnapshot.class))
            .or(equivalentTo(AdmittedProblemSnapshot.class))
            .or(equivalentTo(CheckCandidate.class));
    private static final ArchRule ASSESSMENT_BOUNDARY = noClasses()
            .that(CONSUMER.and(not(BOARD_SEAL)).and(not(BOARD_SEAL_CALLER)))
            .should()
            .dependOnClassesThat(RAW_ACCESS)
            .because("the assessment port checks the readers of each check");
    private static final ArchRule BOARD_SEAL_CALLER_BOUNDARY = noClasses()
            .that(BOARD_SEAL_CALLER)
            .should()
            .dependOnClassesThat(RAW_ACCESS.and(not(BOARD_SEAL)).and(not(BOARD_SEAL_CALLER)))
            .because("the assessment port checks the readers of each check");
    private static final ArchRule BOARD_SEAL_BOUNDARY = noClasses()
            .that(BOARD_SEAL)
            .should()
            .dependOnClassesThat(RAW_ACCESS.and(not(BOARD_SEAL)).and(not(SEALED_BOARD_ROWS)))
            .because("the board seal reads only the sealed rows of its own board review");
    private static final ArchRule DIRECT_BOUNDARY = noClasses()
            .that(CONSUMER)
            .should()
            .dependOnClassesThat(DIRECT_RAW_READER)
            .because("the assessment port checks the readers of each check");
    private static final DescribedPredicate<JavaClass> PRIVACY_ADAPTER = assignableTo(PersonDataCatalog.class)
            .or(assignableTo(PersonDataContributor.class))
            .or(assignableTo(AccountAbsorptionContributor.class));
    // The ledger subscriber uses a JDBC statement for LISTEN and a ping. It does not fetch rows.
    private static final ArchRule DECLARED_SQL = DeclaredSqlArchTest.checkedSqlOnly(
            CONSUMER.and(not(PRIVACY_ADAPTER).or(assignableTo(ItemParts.class))),
            assignableTo(PreparedStatement.class).or(assignableTo(ResultSet.class)));
    private static final ArchRule RAW_METHODS = noClasses()
            .that(CONSUMER)
            .should(new ArchCondition<>("call a raw review read") {
                @Override
                public void check(JavaClass type, ConditionEvents events) {
                    for (var access : type.getCodeUnitAccessesFromSelf()) {
                        if (callsRawMethod(access)) {
                            events.add(SimpleConditionEvent.satisfied(type, access.getDescription()));
                        }
                    }
                }
            });

    /**
     * Everybody who opens a board reads its feedback, so neither what the model reads nor the check of its answer can hold
     * anything about the person who asked for the review.
     */
    private static final DescribedPredicate<JavaClass> BOARD_FEEDBACK = BOARD_SEAL.or(belongToAnyOf(BoardPost.class));

    private static final ArchRule BOARD_FEEDBACK_NAMES_NO_PERSON = noClasses()
            .that(BOARD_FEEDBACK)
            .should()
            .dependOnClassesThat(resideInAnyPackage(
                            BASE_PACKAGE + ".accounts..",
                            BASE_PACKAGE + ".context..",
                            BASE_PACKAGE + ".mentoring.conversations..",
                            BASE_PACKAGE + ".mentoring.sessions.web..",
                            BASE_PACKAGE + ".profile..",
                            BASE_PACKAGE + ".plans..",
                            BASE_PACKAGE + ".mentoring.conversations.telemetry..")
                    .and(DescribedPredicate.describe(
                            "outside board feedback", type -> !BOARD_FEEDBACK.test(type.getBaseComponentType()))));

    @Test
    void shouldGiveBoardFeedbackNothingAboutItsRequester() {
        BOARD_FEEDBACK_NAMES_NO_PERSON.check(classes);
    }

    @Test
    void shouldReadChecksThroughTheAssessmentPort() {
        ASSESSMENT_BOUNDARY.check(classes);
        BOARD_SEAL_BOUNDARY.check(classes);
        BOARD_SEAL_CALLER_BOUNDARY.check(classes);
        DECLARED_SQL.check(classes);
        RAW_METHODS.check(classes);
    }

    @Test
    void shouldLetOnlyTheBoardSealReadItsSealedRows() {
        var fixture = new ClassFileImporter()
                .importClasses(
                        SealedRowsFixture.class,
                        HistoryRowsFixture.class,
                        SealedRowsOutsideBoardFixture.class,
                        SealedReviewReads.class,
                        SealedReviewReads.SealedBoardCheck.class,
                        AdmittedCheckSnapshot.class,
                        CheckCandidate.class,
                        CheckHistoryEntry.class);
        assertThat(BOARD_SEAL_BOUNDARY.evaluate(fixture).getFailureReport().getDetails())
                .isNotEmpty()
                .allSatisfy(failure -> assertThat(failure).contains(HistoryRowsFixture.class.getName()))
                .anySatisfy(failure -> assertThat(failure).contains("<" + CheckHistoryEntry.class.getName()));
        assertReader(
                ASSESSMENT_BOUNDARY.evaluate(fixture).getFailureReport().getDetails(),
                SealedRowsOutsideBoardFixture.class,
                SealedReviewReads.class);
    }

    @Test
    void shouldRejectDirectJavaReadersAndAnExternalSqlReader() {
        var rawTypes = List.of(CheckHistoryQuery.class, CheckEvidenceQuery.class, ReviewRepository.class, Review.class);
        var fixture = new ClassFileImporter()
                .importClasses(
                        AssessmentReadFixture.class,
                        DirectPartReader.class,
                        JdbcReader.class,
                        DeclaredReader.class,
                        DirectReviewRepository.class,
                        CheckHistoryQuery.class,
                        CheckEvidenceQuery.class,
                        ReviewRepository.class,
                        Review.class);
        var failures = DIRECT_BOUNDARY.evaluate(fixture).getFailureReport().getDetails();
        for (var rawType : rawTypes) {
            assertReader(failures, AssessmentReadFixture.class, rawType);
        }
        assertReader(failures, DirectPartReader.class, JdbcReader.class);
        assertReader(failures, DirectPartReader.class, DeclaredReader.class);
        assertReader(failures, DirectPartReader.class, DirectReviewRepository.class);
    }

    @Test
    void shouldRejectRuntimeSqlAssemblyInAPartReader() {
        var fixture = new ClassFileImporter().importClasses(FormattedSqlSource.class);
        assertReader(
                DECLARED_SQL.evaluate(fixture).getFailureReport().getDetails(),
                FormattedSqlSource.class,
                JdbcOperations.class);
    }

    @Test
    void shouldRejectRuntimeSqlExecutionInConversation() {
        var fixture = new ClassFileImporter().importClasses(AssessmentSqlFixture.RuntimeQuery.class);
        assertReader(
                DECLARED_SQL.evaluate(fixture).getFailureReport().getDetails(),
                AssessmentSqlFixture.RuntimeQuery.class,
                NamedParameterJdbcOperations.class);
    }

    @Test
    void shouldRejectReadingRawReviewStatusThroughAnAttributionReader() {
        var fixture = new ClassFileImporter()
                .importClasses(
                        AssessmentReadFixture.class, ReviewAssignmentQuery.class, ReviewAssignmentQueryService.class);
        var failures = RAW_METHODS.evaluate(fixture).getFailureReport().getDetails();
        assertThat(failures)
                .hasSize(2)
                .anySatisfy(detail -> assertThat(detail).contains("ReviewAssignmentQuery.recordedForDeveloper("))
                .anySatisfy(
                        detail -> assertThat(detail).contains("ReviewAssignmentQueryService.recordedForDeveloper("));
    }

    private static DescribedPredicate<JavaClass> named(String suffix) {
        return DescribedPredicate.describe(
                BASE_PACKAGE + suffix,
                type -> type.getName().equals(BASE_PACKAGE + suffix)
                        || type.getName().startsWith(BASE_PACKAGE + suffix + "$"));
    }

    static boolean callsRawMethod(JavaCodeUnitAccess<?> access) {
        return access.getTargetOwner().getAllMethods().stream()
                .filter(method -> method.getName().equals(access.getName()))
                .filter(method ->
                        method.getRawParameterTypes().equals(access.getTarget().getRawParameterTypes()))
                .anyMatch(method -> method.isAnnotatedWith(RawCheckAccess.class));
    }

    private static void assertReader(List<String> failures, Class<?> consumer, Class<?> reader) {
        String target = "<" + reader.getName();
        assertThat(failures)
                .anySatisfy(failure ->
                        assertThat(failure).contains(consumer.getName()).containsAnyOf(target + ">", target + "."));
    }

    /** A rule asks about the target of every dependency, so it asks about most classes many times. */
    private static DescribedPredicate<JavaClass> oncePerClass(DescribedPredicate<JavaClass> predicate) {
        Map<JavaClass, Boolean> answers = new ConcurrentHashMap<>();
        return DescribedPredicate.describe(
                predicate.getDescription(), type -> answers.computeIfAbsent(type, predicate::test));
    }

    private static boolean readsDirectly(JavaClass type) {
        return type.isAssignableTo(MARKED_RAW)
                || (type.getPackageName().startsWith(BASE_PACKAGE + ".")
                        && (usesRawDomain(type)
                                || AssessmentQueryArchitectureTest.containsCheckSql(type)
                                || type.getAllMethods().stream()
                                        .anyMatch(AssessmentQueryArchitectureTest::readsCheckQuery)));
    }

    @Test
    void shouldRejectRawCheckReadsFromAPartReader() {
        var fixture = new ClassFileImporter()
                .importClasses(
                        LeakySource.class,
                        History.class,
                        EntryText.class,
                        EntryCount.class,
                        ConcreteHistory.class,
                        MetadataReader.class,
                        NativeHistory.class,
                        JdbcHistory.class,
                        JdbcFacade.class,
                        DerivedHistory.class,
                        DerivedReport.class,
                        ReviewRows.class,
                        ReviewCount.class,
                        RawStatus.class,
                        ResultText.class,
                        DigestText.class,
                        ReviewCheck.class,
                        WrappedHistory.class,
                        HistoryBundle.class,
                        CheckHistoryEntry.class,
                        ReviewRepository.class,
                        ReviewAssignmentQuery.class,
                        Review.class);
        var failures = ASSESSMENT_BOUNDARY.evaluate(fixture).getFailureReport().getDetails();
        for (var reader : List.of(
                History.class,
                EntryText.class,
                EntryCount.class,
                WrappedHistory.class,
                MetadataReader.class,
                JdbcHistory.class,
                JdbcFacade.class,
                DerivedReport.class,
                DerivedHistory.class,
                ReviewRows.class,
                ReviewCount.class,
                RawStatus.class,
                DigestText.class,
                Review.class)) {
            String target = "<" + reader.getName();
            assertThat(failures)
                    .anySatisfy(failure -> assertThat(failure)
                            .contains(LeakySource.class.getName())
                            .containsAnyOf(target + ">", target + "."));
        }
    }

    @Test
    void shouldKeepIntegrationTypesOutsideThePort() {
        domainNeutral(AssessmentPort.class).check(classes);
    }

    @Test
    void shouldRejectAnIntegrationTypeInAPortRecord() {
        var fixture =
                new ClassFileImporter().importClasses(PortWithProviderType.class, PortWithProviderType.Work.class);
        assertThat(domainNeutral(PortWithProviderType.class)
                        .evaluate(fixture)
                        .getFailureReport()
                        .getDetails())
                .anySatisfy(failure -> assertThat(failure)
                        .contains(PortWithProviderType.Work.class.getName(), ItemRef.class.getName()));
    }

    private static boolean isRaw(JavaClass type) {
        return STORAGE.test(type)
                || type.isAssignableTo(MARKED_RAW)
                || type.getEnclosingClass()
                        .map(AssessmentBoundaryArchitectureTest::isRaw)
                        .orElse(false);
    }

    private static boolean carriesRawData(JavaClass type, Set<JavaClass> visited) {
        if (!visited.add(type)) return false;
        return isRaw(type)
                || (type.isRecord()
                        && type.getFields().stream()
                                .filter(field -> !field.getModifiers().contains(JavaModifier.STATIC))
                                .flatMap(field -> field.getType().getAllInvolvedRawTypes().stream())
                                .anyMatch(component -> carriesRawData(component, visited)));
    }

    private static boolean returnsRawData(JavaClass type) {
        return type.getAllMethods().stream()
                .flatMap(method -> method.getReturnType().getAllInvolvedRawTypes().stream())
                .anyMatch(returnType -> carriesRawData(returnType, new HashSet<>()));
    }

    private static boolean callsRawQuery(JavaClass type) {
        return Stream.concat(type.getMethodCallsFromSelf().stream(), type.getMethodReferencesFromSelf().stream())
                .anyMatch(AssessmentBoundaryArchitectureTest::readsRawCall);
    }

    private static boolean readsRawCall(JavaCodeUnitAccess<?> access) {
        var receiver = access.getTargetOwner();
        var method = access.getTarget().resolveMember();
        // An abstract repository method runs its own query. Other methods' constants do not widen that projection.
        boolean declaredQuery =
                (receiver.isAssignableTo(Repository.class) || receiver.isAnnotatedWith(RepositoryDefinition.class))
                        && method.filter(target -> target.getModifiers().contains(JavaModifier.ABSTRACT)
                                        && hasDeclaredQuery(target))
                                .isPresent();
        return isRaw(receiver)
                || callsRawMethod(access)
                || (!declaredQuery && AssessmentQueryArchitectureTest.containsCheckSql(receiver))
                || method.stream()
                        .anyMatch(target -> readsRawQuery(target, receiver)
                                || copiesCheckFields(target)
                                || target.getReturnType().getAllInvolvedRawTypes().stream()
                                        .anyMatch(returnType -> carriesRawData(returnType, new HashSet<>())));
    }

    private static boolean readsRawQuery(JavaCodeUnit method, JavaClass receiver) {
        if (AssessmentQueryArchitectureTest.readsCheckQuery(method)) return true;
        if (hasDeclaredQuery(method)) return false;
        return receiver.getPackageName().startsWith(BASE_PACKAGE + ".")
                && (usesRawDomain(receiver)
                        || (receiver.isInterface()
                                && !receiver.isAssignableTo(Repository.class)
                                && receiver.getAllSubclasses().stream()
                                        .filter(repository -> inProduction(repository) == inProduction(receiver))
                                        .anyMatch(AssessmentBoundaryArchitectureTest::usesRawDomain)));
    }

    private static boolean hasDeclaredQuery(JavaCodeUnit method) {
        return method.isAnnotatedWith(Query.class) || method.isAnnotatedWith(NativeQuery.class);
    }

    private static boolean copiesCheckFields(JavaCodeUnit method) {
        return Stream.concat(method.getMethodCallsFromSelf().stream(), method.getMethodReferencesFromSelf().stream())
                .flatMap(call -> call.getTarget().resolveMember().stream())
                .flatMap(target -> target.getFieldAccesses().stream())
                .filter(access -> access.getAccessType() == AccessType.GET)
                .flatMap(access -> access.getTarget().resolveMember().stream())
                .anyMatch(field -> field.isAnnotatedWith(RawCheckAccess.class));
    }

    private static boolean usesRawDomain(JavaClass repository) {
        if (repository.isAnnotatedWith(RepositoryDefinition.class)) {
            return repository
                    .getAnnotationOfType(RepositoryDefinition.class)
                    .domainClass()
                    .isAnnotationPresent(RawCheckAccess.class);
        }
        return repository.isAssignableTo(Repository.class)
                && repository.getInterfaces().stream()
                        .flatMap(parent -> parent.getAllInvolvedRawTypes().stream())
                        .anyMatch(type -> type.isAnnotatedWith(Entity.class) && isRaw(type));
    }

    private static ArchRule domainNeutral(Class<?> port) {
        var contract = DescribedPredicate.<JavaClass>describe(
                "part of " + port.getSimpleName(), type -> belongsTo(type, port));
        return noClasses().that(contract).should().dependOnClassesThat().resideInAnyPackage(INTEGRATION_CODE);
    }

    private static boolean belongsTo(JavaClass type, Class<?> contract) {
        return type.isEquivalentTo(contract)
                || type.getEnclosingClass()
                        .map(enclosing -> belongsTo(enclosing, contract))
                        .orElse(false);
    }

    private interface History {
        List<CheckHistoryEntry> latest(long workspaceId, long accountId);
    }

    private record ConcreteHistory(CheckHistoryQuery query) {
        List<CheckHistoryEntry> latest(long workspaceId, long accountId) {
            return query.forDeveloper(workspaceId, accountId, Instant.EPOCH, 1);
        }
    }

    @RequiredArgsConstructor
    private static final class EntryText {
        private final CheckHistoryEntry entry;

        @Nullable
        String summary() {
            return entry.summary();
        }
    }

    @RequiredArgsConstructor
    private static final class EntryCount {
        private final ConcreteHistory history;

        int count(long workspaceId, long accountId) {
            return history.latest(workspaceId, accountId).size();
        }
    }

    private record HistoryBundle(List<CheckHistoryEntry> entries) {}

    private interface WrappedHistory {
        HistoryBundle latest(long workspaceId, long accountId);
    }

    private interface NativeHistory {
        @Query(value = "SELECT j.report FROM review j WHERE j.workspace_id = :workspaceId", nativeQuery = true)
        List<String> text(long workspaceId);
    }

    private interface DerivedHistory extends Repository<Review, UUID>, DerivedReport {}

    private interface ReviewRows extends CrudRepository<Review, UUID> {}

    @RequiredArgsConstructor
    private static final class ReviewCount {
        private final ReviewRows rows;

        long count() {
            return rows.count();
        }
    }

    private interface DerivedReport {
        List<Report> findByWorkspaceId(long workspaceId);

        interface Report {
            JsonNode getReport();
        }
    }

    private record MetadataReader(NativeHistory history) {
        List<String> text(long workspaceId) {
            return history.text(workspaceId);
        }
    }

    private record JdbcHistory(NamedParameterJdbcOperations jdbc) {
        void text(long workspaceId) {
            jdbc.queryForList(
                    "SELECT report::text FROM review WHERE workspace_id = :workspaceId",
                    Map.of("workspaceId", workspaceId),
                    String.class);
        }
    }

    private record JdbcFacade(JdbcHistory history) {
        void text(long workspaceId) {
            history.text(workspaceId);
        }
    }

    @RequiredArgsConstructor
    private static final class ResultText {
        private final List<ReviewCheck> checks;

        List<String> summaries() {
            return checks.stream()
                    .map(ReviewCheck::getSummary)
                    .filter(Objects::nonNull)
                    .toList();
        }
    }

    @RequiredArgsConstructor
    private static final class DigestText {
        private final ResultText reader;

        List<String> render() {
            return reader.summaries();
        }
    }

    @RequiredArgsConstructor
    private static final class RawStatus {
        private final ReviewAssignmentQuery assignments;

        int count(long workspaceId, long accountId, UUID reviewId) {
            return assignments
                    .recordedForDeveloper(
                            workspaceId, accountId, List.of(new ReviewAssignmentQuery.ReviewedItem(reviewId, 1)))
                    .size();
        }
    }

    private interface PortWithProviderType {
        record Work(ItemRef item) {}
    }

    private interface PartReader extends ItemParts<AccessParameters> {
        @Override
        default Map<String, Kind> kinds() {
            throw new UnsupportedOperationException();
        }

        @Override
        default Candidates query(ItemAccess<AccessParameters> access, ItemParts.Query query) {
            throw new UnsupportedOperationException();
        }

        @Override
        default Optional<String> visibility(ItemAccess<AccessParameters> access, Address address) {
            throw new UnsupportedOperationException();
        }
    }

    private record LeakySource(
            History typed,
            EntryText text,
            EntryCount count,
            WrappedHistory wrapped,
            MetadataReader metadata,
            JdbcHistory jdbc,
            JdbcFacade jdbcFacade,
            DerivedReport derived,
            DerivedHistory repository,
            ReviewRows reviewRows,
            ReviewCount reviewCount,
            DigestText digest,
            RawStatus rawStatus,
            ReviewRepository reviews)
            implements PartReader {
        @Override
        public Answer open(ItemAccess<AccessParameters> access, Address address) {
            var reviewId = UUID.randomUUID();
            typed.latest(1L, 2L);
            text.summary();
            count.count(1L, 2L);
            wrapped.latest(1L, 2L);
            metadata.text(1L);
            jdbc.text(1L);
            jdbcFacade.text(1L);
            if (derived.findByWorkspaceId(1L).stream()
                    .anyMatch(found -> found.getReport().isObject())) return Gap.INCOMPLETE;
            repository.findByWorkspaceId(1L);
            reviewRows.count();
            reviewCount.count();
            digest.render();
            rawStatus.count(1L, 2L, reviewId);
            if (reviews.findByIdAndWorkspaceId(reviewId, 1L)
                    .map(Review::getReport)
                    .isPresent()) return Gap.INCOMPLETE;
            return Gap.REFUSED;
        }
    }

    private record JdbcReader(JdbcOperations jdbc) {
        void read() {
            jdbc.queryForList("SELECT j.report FROM review j", String.class);
        }
    }

    private interface DirectReviewRepository extends Repository<Review, UUID> {}

    private interface DeclaredReader {
        @NativeQuery("SELECT j.report FROM review j")
        List<String> read();
    }

    private record DirectPartReader(JdbcReader reader, DeclaredReader declared, DirectReviewRepository reviews)
            implements PartReader {
        @Override
        public Answer open(ItemAccess<AccessParameters> access, Address address) {
            reader.read();
            declared.read();
            return Gap.REFUSED;
        }
    }

    private record FormattedSqlSource(JdbcOperations jdbc) implements PartReader {
        @Override
        public Answer open(ItemAccess<AccessParameters> access, Address address) {
            jdbc.queryForList("SELECT j.%s FROM %s j".formatted("report", "review"), String.class);
            return Gap.REFUSED;
        }
    }
}
