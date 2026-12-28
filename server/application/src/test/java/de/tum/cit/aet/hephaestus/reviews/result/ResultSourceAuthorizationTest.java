package de.tum.cit.aet.hephaestus.reviews.result;

import static de.tum.cit.aet.hephaestus.reviews.result.ResultTestFixtures.facts;
import static de.tum.cit.aet.hephaestus.reviews.result.ResultTestFixtures.resultBuilder;
import static de.tum.cit.aet.hephaestus.reviews.result.ResultTestFixtures.withSourceKinds;
import static de.tum.cit.aet.hephaestus.reviews.result.ResultTestFixtures.withoutSourceKinds;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.people.People;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.practices.contract.ReviewablePractices;
import de.tum.cit.aet.hephaestus.reviews.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemCopiedIdentityRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemCustody;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.spi.SourceReadAudience;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ResultSourceAuthorizationTest extends BaseUnitTest {
    final ProductItemQuery items = mock(ProductItemQuery.class);
    final Removals removals = mock(Removals.class);
    final PersonIdentityResolver people = mock(PersonIdentityResolver.class);
    final People accounts = mock(People.class);
    final ItemSourceAccess source = mock(ItemSourceAccess.class);
    final ClasspathSourceCatalogRegistry catalog = mock(ClasspathSourceCatalogRegistry.class);
    final ProblemRepository problems = mock(ProblemRepository.class);
    final WorkItems itemRows = mock(WorkItems.class);
    final JsonMapper json = new JsonMapper();
    final SourceUsePurpose purpose = SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW;
    final ItemRef item = new ItemRef(1, 2, new ItemKind("scm.pull_request"), 3L, null, null);
    final UUID job = UUID.randomUUID();
    private static final UUID REVIEW = UUID.randomUUID();
    final Result result =
            Result.builder().id(UUID.randomUUID()).workspaceId(1).itemId(2).build();
    final ResultRepository results = mock(ResultRepository.class);
    final ReviewItemRepository assignments = mock(ReviewItemRepository.class);
    final HistoryCustodyQuery custody = mock(HistoryCustodyQuery.class);
    /** Reads each member's copied identities from its detail, where these fixtures keep them. */
    final ReviewItemCustody custodies =
            Mockito.spy(new ReviewItemCustody(mock(ReviewItemCopiedIdentityRepository.class), json));

    final ReviewablePractices practices = mock(ReviewablePractices.class);

    final ResultSourceAuthorization authorization = new ResultSourceAuthorization(
            items,
            assignments,
            custody,
            results,
            custodies,
            catalog,
            removals,
            people,
            accounts,
            problems,
            itemRows,
            new ResultWorkRefusals(List.of(source), mock(SourceSuppressions.class), practices));

    @BeforeEach
    void custodyFromDetail() {
        // These fixtures keep each member's whole custody in its detail; the database keeps the identities as rows.
        Mockito.lenient()
                .doAnswer(call -> {
                    Collection<ReviewItem> members = call.getArgument(1);
                    var custody = new HashMap<ReviewItem.Id, HistoryCustody>();
                    for (var member : members) {
                        var node = member.getDetail() == null
                                ? null
                                : member.getDetail().path("custody");
                        if (node != null && node.isObject())
                            custody.put(ReviewItemCustody.id(member), json.convertValue(node, HistoryCustody.class));
                    }
                    return custody;
                })
                .when(custodies)
                .custodies(anyLong(), any());
    }

    @BeforeEach
    void storedHistory() {
        // Every history row these fixtures read is still stored; no erasure deleted it after its facts were read.
        Mockito.lenient()
                .when(results.findStoredIds(anyLong(), any()))
                .thenAnswer(call -> List.copyOf(call.<Collection<UUID>>getArgument(1)));
    }

    @BeforeEach
    void availableSource() {
        Mockito.lenient().when(items.find(1, 2)).thenReturn(Optional.of(item));
        // A read of many rows reads their items at once; it finds what the single lookup finds.
        Mockito.lenient().when(items.findAll(eq(1L), any())).thenAnswer(call -> {
            Collection<Long> ids = call.getArgument(1);
            return ids.contains(2L) ? Map.of(2L, item) : Map.of();
        });
        Mockito.lenient().when(source.kinds()).thenReturn(Set.of(item.kind()));
        Mockito.lenient().when(source.permits(item, purpose)).thenReturn(true);
    }

    HistoryCustody receipt(List<PersonCopyIdentity> copies) {
        return new HistoryCustody(true, false, copies, List.of(), List.of(job));
    }

    @Test
    void developerlessProofUsesItsCapturedCustodyAndCurrentSourceAuthority() {
        assertThat(authorization.authorized(result.facts(), receipt(List.of()), purpose))
                .isTrue();
        when(source.permits(item, purpose)).thenReturn(false);
        assertThat(authorization.authorized(result.facts(), receipt(List.of()), purpose))
                .isFalse();
    }

    @Test
    void unknownCustodyAndSuppressedProducerAreUnavailable() {
        assertThat(authorization.authorized(
                        result.facts(), new HistoryCustody(false, false, List.of(), List.of(), List.of()), purpose))
                .isFalse();
        when(removals.held(Removals.Held.REVIEW_JOB, Set.of(job))).thenReturn(Set.of(job));
        assertThat(authorization.authorized(result.facts(), receipt(List.of()), purpose))
                .isFalse();
    }

    @Test
    void shouldKeepAResultReadableWhenAQuotedPersonChoosesNoAiUntilThatPersonIsSuppressed() {
        var copy = new PersonCopyIdentity("GITHUB", "https://github.com", "native-7", null);
        when(people.providers())
                .thenReturn(List.of(new PersonIdentityResolver.Provider(8, "GITHUB", "https://github.com")));
        when(people.accountFor(new PersonIdentity(8, "native-7", null))).thenReturn(Optional.of(7L));
        when(accounts.find(7))
                .thenReturn(Optional.of(
                        new People.AccountView(7, Account.Status.UNCLAIMED, "Person", AiChoice.CLOUD, null, true)));
        assertThat(authorization.authorized(result.facts(), receipt(List.of(copy)), purpose))
                .isTrue();
        when(accounts.find(7))
                .thenReturn(Optional.of(
                        new People.AccountView(7, Account.Status.UNCLAIMED, "Person", AiChoice.NO_AI, null, true)));
        assertThat(authorization.authorized(result.facts(), receipt(List.of(copy)), purpose))
                .isTrue();
        when(removals.isRemoved(8, "native-7", null)).thenReturn(true);
        assertThat(authorization.authorized(result.facts(), receipt(List.of(copy)), purpose))
                .isFalse();
    }

    /** What the record says of a person's part in the change, their account, and whether AI may read the result. */
    record MakerCase(@Nullable Boolean madeChange, Account.Status status, AiChoice choice, boolean permitted) {}

    static Stream<MakerCase> makerCases() {
        return Stream.of(
                new MakerCase(true, Account.Status.ACTIVE, AiChoice.CLOUD, true),
                new MakerCase(true, Account.Status.UNCLAIMED, AiChoice.CLOUD, true),
                new MakerCase(true, Account.Status.ACTIVE, AiChoice.NO_AI, false),
                new MakerCase(true, Account.Status.BLOCKED, AiChoice.CLOUD, false),
                new MakerCase(false, Account.Status.ACTIVE, AiChoice.NO_AI, true),
                new MakerCase(false, Account.Status.BLOCKED, AiChoice.CLOUD, true),
                new MakerCase(null, Account.Status.ACTIVE, AiChoice.NO_AI, true),
                new MakerCase(null, Account.Status.BLOCKED, AiChoice.CLOUD, true));
    }

    /** The result names no practice version, so it counts as one that could read the change. */
    @ParameterizedTest
    @MethodSource("makerCases")
    void shouldRefuseAResultThatCouldReadTheChangeOfAPersonWhoRefusesNow(MakerCase maker) {
        var copy = quotedPerson(7).withMadeChange(maker.madeChange());
        account(7, maker.status(), maker.choice());

        assertThat(authorization.authorized(result.facts(), receipt(List.of(copy)), purpose))
                .isEqualTo(maker.permitted());
    }

    @Test
    void shouldRefuseAResultFromAnUnreadablePracticeVersionWhenItsMakerRefuses() {
        var copy = quotedPerson(7).withMadeChange(true);
        var pinned = resultBuilder(result).practiceVersionId(42L).build();
        var facts = withSourceKinds(pinned.facts(), List.of());
        when(practices.contents(1, Set.of(42L))).thenReturn(Map.of());
        account(7, Account.Status.ACTIVE, AiChoice.NO_AI);

        assertThat(authorization.authorized(facts, receipt(List.of(copy)), purpose))
                .isFalse();

        account(7, Account.Status.ACTIVE, AiChoice.CLOUD);
        assertThat(authorization.authorized(facts, receipt(List.of(copy)), purpose))
                .isTrue();
    }

    /** Each reason for which nobody can tell whether a result read the change, and one result that tells it. */
    static Stream<Arguments> couldReadCases() {
        var core = List.of("scm.pull-request.core");
        var unreadable = new JsonMapper().readTree("[{\"sourceKind\":\"No source kind\"}]");
        var readable = new JsonMapper().readTree("[{\"sourceKind\":\"scm.pull-request.core\"}]");
        return Stream.of(
                Arguments.of("tells it", core, readable, Optional.of(Set.of()), false),
                Arguments.of("a source has no name", null, readable, Optional.of(Set.of()), true),
                Arguments.of(
                        "a source cannot be read", List.of("No source kind"), readable, Optional.of(Set.of()), true),
                Arguments.of("a citation cannot be read", core, unreadable, Optional.of(Set.of()), true),
                Arguments.of("the practice version cannot be read", core, readable, Optional.empty(), true));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("couldReadCases")
    void shouldCountAResultAsOneThatReadTheChangeWhenNobodyCanTell(
            String reason,
            @Nullable List<String> kinds,
            JsonNode citations,
            Optional<Set<SourceKind>> declared,
            boolean couldRead) {
        var problem = mock(Problem.class);
        Mockito.lenient().when(problem.getCitations()).thenReturn(citations);
        var reads = new ResultWorkRefusals.SourceReads() {
            @Override
            public List<Problem> problems(ResultFacts result) {
                return List.of(problem);
            }

            @Override
            public Optional<Set<SourceKind>> declaredSources(ResultFacts result) {
                return declared;
            }
        };

        assertThat(ResultWorkRefusals.couldReadPart(source, withSourceKinds(result.facts(), kinds), reads))
                .as(reason)
                .isEqualTo(couldRead);
    }

    /** What the record of one job says or names that keeps the text of that job, and not of another one. */
    enum JobRefusal {
        NO_RECORD,
        INCOMPLETE,
        REFUSED,
        HELD_JOB,
        REMOVED_PERSON,
        DELETED_ACCOUNT,
        MAKER_WITHOUT_AI,
        REPOSITORY_NOT_MONITORED,
        ERASED_AUTHOR
    }

    @ParameterizedTest
    @EnumSource(JobRefusal.class)
    void shouldKeepTheStoredTextOfOnlyTheJobWhoseRecordRefuses(JobRefusal refusal) {
        var other = UUID.randomUUID();
        var allowed = quotedPerson(20).withMadeChange(true);
        account(20, Account.Status.ACTIVE, AiChoice.CLOUD);
        var refusing = quotedPerson(7).withMadeChange(refusal == JobRefusal.MAKER_WITHOUT_AI);
        account(
                7,
                refusal == JobRefusal.DELETED_ACCOUNT ? Account.Status.DELETED : Account.Status.ACTIVE,
                refusal == JobRefusal.MAKER_WITHOUT_AI ? AiChoice.NO_AI : AiChoice.CLOUD);
        var people = switch (refusal) {
            case REMOVED_PERSON, DELETED_ACCOUNT, MAKER_WITHOUT_AI -> List.of(refusing);
            case ERASED_AUTHOR -> List.<PersonCopyIdentity>of();
            default -> List.of(allowed);
        };
        Mockito.lenient()
                .when(removals.isRemoved(8, "native-7", null))
                .thenReturn(refusal == JobRefusal.REMOVED_PERSON);
        Mockito.lenient()
                .when(removals.held(Removals.Held.REVIEW_JOB, Set.of(other)))
                .thenReturn(refusal == JobRefusal.HELD_JOB ? Set.of(other) : Set.of());
        Mockito.lenient()
                .when(source.partlyErased(any()))
                .thenReturn(refusal == JobRefusal.ERASED_AUTHOR ? Set.of(item) : Set.of());
        var records = new HashMap<UUID, HistoryCustody>();
        records.put(job, receipt(List.of(allowed)));
        if (refusal != JobRefusal.NO_RECORD)
            records.put(
                    other,
                    new HistoryCustody(
                            refusal != JobRefusal.INCOMPLETE,
                            refusal == JobRefusal.REFUSED,
                            people,
                            refusal == JobRefusal.REPOSITORY_NOT_MONITORED ? List.of(9L) : List.of(),
                            List.of(other)));
        when(custody.findEach(eq(1L), any())).thenReturn(records);

        assertThat(authorization.permitsJobs(1, REVIEW, 2, List.of(job, other), purpose))
                .containsExactly(job);
    }

    /** What keeps the text of every job of a review. */
    enum ReviewRefusal {
        NOBODY,
        SOURCE,
        PART_WITHHELD,
        DEVELOPER_WITHOUT_AI,
        BLOCKED_DEVELOPER
    }

    @ParameterizedTest
    @EnumSource(ReviewRefusal.class)
    void shouldKeepTheStoredTextOfEachJobWhenTheWorkOrADeveloperRefuses(ReviewRefusal refusal) {
        account(
                5,
                refusal == ReviewRefusal.BLOCKED_DEVELOPER ? Account.Status.BLOCKED : Account.Status.ACTIVE,
                refusal == ReviewRefusal.DEVELOPER_WITHOUT_AI ? AiChoice.NO_AI : AiChoice.CLOUD);
        Mockito.lenient().when(assignments.people(1, REVIEW)).thenReturn(List.of(5L));
        Mockito.lenient().when(source.permits(item, purpose)).thenReturn(refusal != ReviewRefusal.SOURCE);
        Mockito.lenient()
                .when(source.partlyWithheld(any(), eq(SourceReadAudience.PROCESSING)))
                .thenReturn(refusal == ReviewRefusal.PART_WITHHELD ? Set.of(item) : Set.of());
        Mockito.lenient().when(custody.findEach(eq(1L), any())).thenReturn(Map.of(job, receipt(List.of())));

        assertThat(authorization.permitsJobs(1, REVIEW, 2, List.of(job), purpose))
                .isEqualTo(refusal == ReviewRefusal.NOBODY ? Set.of(job) : Set.of());
    }

    /** What a record says of its people, and whether an erased author of the change refuses the result. */
    record ErasedCase(List<@Nullable Boolean> madeChange, boolean permitted) {}

    static Stream<ErasedCase> erasedCases() {
        return Stream.of(
                new ErasedCase(List.of(), false),
                new ErasedCase(Collections.singletonList(null), false),
                new ErasedCase(Arrays.asList(false, null), false),
                new ErasedCase(List.of(false), true),
                new ErasedCase(List.of(true, false), true));
    }

    @ParameterizedTest
    @MethodSource("erasedCases")
    void shouldAskForAnErasedAuthorOnlyWhenTheRecordDoesNotTellWhoMadeTheChange(ErasedCase recorded) {
        var copies = new ArrayList<PersonCopyIdentity>();
        for (var made : recorded.madeChange())
            copies.add(quotedPerson(20 + copies.size()).withMadeChange(made));
        for (int person = 0; person < copies.size(); person++)
            account(20 + person, Account.Status.ACTIVE, AiChoice.CLOUD);

        assertThat(authorization.authorized(result.facts(), receipt(copies), purpose))
                .isTrue();
        Mockito.lenient().when(source.partlyErased(any())).thenReturn(Set.of(item));
        assertThat(authorization.authorized(result.facts(), receipt(copies), purpose))
                .isEqualTo(recorded.permitted());
    }

    /** The account of a person another developer's result quotes, and whether AI processing may still read it. */
    record QuotedCase(Account.Status status, @Nullable AiChoice choice, boolean permitted) {}

    static Stream<QuotedCase> quotedCases() {
        return Stream.of(
                new QuotedCase(Account.Status.ACTIVE, AiChoice.CLOUD, true),
                new QuotedCase(Account.Status.ACTIVE, AiChoice.NO_AI, true),
                new QuotedCase(Account.Status.BLOCKED, AiChoice.CLOUD, true),
                new QuotedCase(Account.Status.UNCLAIMED, null, true),
                new QuotedCase(Account.Status.DELETING, AiChoice.CLOUD, false),
                new QuotedCase(Account.Status.DELETED, AiChoice.CLOUD, false));
    }

    @ParameterizedTest
    @MethodSource("quotedCases")
    void shouldReadAnotherDevelopersResultUnlessTheQuotedPersonIsBeingErased(QuotedCase quoted) {
        var copy = quotedPerson(7);
        account(7, quoted.status(), quoted.choice());
        account(5, Account.Status.ACTIVE, AiChoice.CLOUD);
        var theirs = resultBuilder(result).developerId(5L).build();

        assertThat(authorization.authorized(theirs.facts(), receipt(List.of(copy)), purpose))
                .isEqualTo(quoted.permitted());
    }

    @Test
    void shouldRefuseAResultAboutADeveloperWhoChoseNoAiOrIsBlockedWhenItsCaptureCopiedTheirOwnWords() {
        var own = quotedPerson(5);
        var about = resultBuilder(result).developerId(5L).build();
        account(5, Account.Status.ACTIVE, AiChoice.CLOUD);
        assertThat(authorization.authorized(about.facts(), receipt(List.of(own)), purpose))
                .isTrue();

        account(5, Account.Status.ACTIVE, AiChoice.NO_AI);
        assertThat(authorization.authorized(about.facts(), receipt(List.of(own)), purpose))
                .isFalse();

        account(5, Account.Status.BLOCKED, AiChoice.CLOUD);
        assertThat(authorization.authorized(about.facts(), receipt(List.of(own)), purpose))
                .isFalse();
    }

    /** One person can have an account at each address of a team. No AI counts at both, a block only at its own. */
    @Test
    void shouldRefuseTheDevelopersOwnWordsWhenTheirAccountAtAnotherAddressChoseNoAi() {
        var own = quotedPerson(5);
        var about = resultBuilder(result).developerId(5L).build();
        account(5, Account.Status.ACTIVE, AiChoice.CLOUD);
        when(people.accountsAtOtherAddresses(new PersonIdentity(8, "native-5", null)))
                .thenReturn(List.of(6L));
        account(6, Account.Status.BLOCKED, AiChoice.CLOUD);
        assertThat(authorization.authorized(about.facts(), receipt(List.of(own)), purpose))
                .isTrue();

        account(6, Account.Status.ACTIVE, AiChoice.NO_AI);
        assertThat(authorization.authorized(about.facts(), receipt(List.of(own)), purpose))
                .isFalse();
    }

    @Test
    void shouldRefuseTheHistoryOfADeveloperWhoChoseNoAiAlsoWhenTheQuotedPersonAllowsAi() {
        var copy = quotedPerson(7);
        account(7, Account.Status.ACTIVE, AiChoice.CLOUD);
        var read = SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW;
        var history = resultBuilder(result)
                .evidenceVersion((short) 0)
                .developerId(5L)
                .reviewId(job)
                .build();
        when(results.findByIdAndWorkspaceId(history.getId(), 1)).thenReturn(Optional.of(history));
        when(source.permits(item, read)).thenReturn(true);
        when(assignments.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(1, job, history.getPracticeId(), 2))
                .thenReturn(Optional.of(ReviewItem.builder()
                        .resultId(history.getId())
                        .jobId(job)
                        .build()));
        when(custody.find(1, List.of(job))).thenReturn(receipt(List.of(copy)));
        account(5, Account.Status.ACTIVE, AiChoice.CLOUD);
        assertThat(authorization.permitsHistory(1, history.getId(), read)).isTrue();

        account(5, Account.Status.ACTIVE, AiChoice.NO_AI);
        assertThat(authorization.permitsHistory(1, history.getId(), read)).isFalse();
    }

    /** A copied identity that the resolver attributes to the account. */
    private PersonCopyIdentity quotedPerson(long accountId) {
        var subject = "native-" + accountId;
        when(people.providers())
                .thenReturn(List.of(new PersonIdentityResolver.Provider(8, "GITHUB", "https://github.com")));
        when(people.accountFor(new PersonIdentity(8, subject, null))).thenReturn(Optional.of(accountId));
        return new PersonCopyIdentity("GITHUB", "https://github.com", subject, null);
    }

    private void account(long id, Account.Status status, @Nullable AiChoice choice) {
        when(accounts.find(id))
                .thenReturn(Optional.of(new People.AccountView(id, status, "Person", choice, null, true)));
    }

    @Test
    void shouldPermitCopiedContributorsWithoutAnyLinkWhenTheyAreNotSuppressed() {
        var person = new PersonCopyIdentity("GITHUB", "https://github.com", "274126659", null);
        var bot = new PersonCopyIdentity("GITHUB", "https://github.com", "235263273", null);
        when(people.providers())
                .thenReturn(List.of(new PersonIdentityResolver.Provider(8, "GITHUB", "https://github.com")));
        when(people.accountFor(new PersonIdentity(8, "274126659", null))).thenReturn(Optional.empty());
        when(people.accountFor(new PersonIdentity(8, "235263273", null))).thenReturn(Optional.empty());
        assertThat(authorization.authorized(result.facts(), receipt(List.of(person, bot)), purpose))
                .isTrue();
        when(removals.isRemoved(8, "235263273", null)).thenReturn(true);
        assertThat(authorization.authorized(result.facts(), receipt(List.of(person, bot)), purpose))
                .isFalse();
    }

    @Test
    void shouldApplyAccountControlsThroughDisabledLinksAndRefuseAMissingAccountRow() {
        var copy = new PersonCopyIdentity("GITHUB", "https://github.com", "native-7", null);
        when(people.providers())
                .thenReturn(List.of(new PersonIdentityResolver.Provider(8, "GITHUB", "https://github.com")));
        when(people.accountFor(new PersonIdentity(8, "native-7", null))).thenReturn(Optional.of(7L));
        assertThat(authorization.authorized(result.facts(), receipt(List.of(copy)), purpose))
                .isFalse();
        when(accounts.find(7))
                .thenReturn(Optional.of(
                        new People.AccountView(7, Account.Status.DELETING, "Person", AiChoice.CLOUD, null, true)));
        assertThat(authorization.authorized(result.facts(), receipt(List.of(copy)), purpose))
                .isFalse();
        when(accounts.find(7))
                .thenReturn(Optional.of(
                        new People.AccountView(7, Account.Status.ACTIVE, "Person", AiChoice.CLOUD, null, true)));
        assertThat(authorization.authorized(result.facts(), receipt(List.of(copy)), purpose))
                .isTrue();
        when(removals.removedAccounts(Set.of(7L))).thenReturn(Set.of(7L));
        assertThat(authorization.authorized(result.facts(), receipt(List.of(copy)), purpose))
                .isFalse();
    }

    @Test
    void shouldRefuseCopiedIdentitiesThatTheExactResolverCannotAttribute() {
        var copy = new PersonCopyIdentity("GITHUB", "https://github.com", "native-7", null);
        when(people.providers())
                .thenReturn(List.of(new PersonIdentityResolver.Provider(8, "GITHUB", "https://github.com")));
        when(people.accountFor(new PersonIdentity(8, "native-7", null)))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT));
        assertThat(authorization.authorized(result.facts(), receipt(List.of(copy)), purpose))
                .isFalse();
        var foreign = new PersonCopyIdentity("GITHUB", "https://github.example", "native-7", null);
        assertThat(authorization.authorized(result.facts(), receipt(List.of(foreign)), purpose))
                .isFalse();
    }

    @Test
    void storedSourceKindUsesCurrentGovernanceRatherThanAnOldDefinition() {
        var evidence = json.createObjectNode();
        evidence.putArray("citations").addObject().put("sourceKind", "scm.pull-request.diff");
        var proof = resultBuilder(result).evidence(evidence).build();
        var kind = new SourceKind("scm.pull-request.diff");
        when(catalog.isSourceUsePermitted(kind, purpose)).thenReturn(false);
        assertThat(authorization.authorized(proof.facts(), receipt(List.of()), purpose))
                .isFalse();
        when(catalog.isSourceUsePermitted(kind, purpose)).thenReturn(true);
        assertThat(authorization.authorized(proof.facts(), receipt(List.of()), purpose))
                .isTrue();
    }

    /**
     * The evidence a history row carries, whether a decision on it asks the source check, and what it decides when the
     * check is not asked. An unnamed source withholds the result before any source is asked.
     */
    record ProofCase(String name, String evidence, boolean asksSources, boolean unaskedDecision) {
        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<ProofCase> proofCases() {
        return Stream.of(
                new ProofCase("cited", "{\"citations\":[{\"sourceKind\":\"scm.pull-request.diff\"}]}", true, false),
                new ProofCase(
                        "path check",
                        "{\"citations\":[],\"inapplicability\":{\"consulted\":[\"scm.pull-request.diff\"]}}",
                        true,
                        false),
                new ProofCase("unnamed citation", "{\"citations\":[{\"sourceKind\":7}]}", false, false),
                new ProofCase("no source", "{}", false, true));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("proofCases")
    void shouldDecideFromTheSourceKindsAndWithholdARowWithoutThem(ProofCase proof) {
        var full =
                resultBuilder(result).evidence(json.readTree(proof.evidence())).build();
        var facts = full.facts();

        // A history row that recorded no source kinds is withheld before any source is asked.
        assertThat(authorization.authorized(withoutSourceKinds(facts), receipt(List.of()), purpose))
                .isFalse();
        if (!proof.asksSources()) {
            assertThat(authorization.authorized(facts, receipt(List.of()), purpose))
                    .isEqualTo(proof.unaskedDecision());
            verify(catalog, never()).isSourceUsePermitted(any(), any());
            return;
        }
        var kind = new SourceKind("scm.pull-request.diff");
        for (boolean permitted : List.of(false, true)) {
            when(catalog.isSourceUsePermitted(kind, purpose)).thenReturn(permitted);
            assertThat(authorization.authorized(facts, receipt(List.of()), purpose))
                    .isEqualTo(permitted);
        }
    }

    @Test
    void shouldKeepMigratedHistoryBehindSourceConsentAndErasureChecks() {
        var history = resultBuilder(result)
                .evidence(json.readTree("{\"citations\":[{\"sourceKind\":\"hephaestus.observation-history\"}]}"))
                .evidenceVersion((short) 0)
                .developerId(7L)
                .reviewId(job)
                .build();
        when(results.findByIdAndWorkspaceId(history.getId(), 1)).thenReturn(Optional.of(history));
        when(accounts.find(7))
                .thenReturn(Optional.of(
                        new People.AccountView(7, Account.Status.ACTIVE, "Person", AiChoice.CLOUD, null, true)));
        when(source.permits(item, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW)).thenReturn(true);
        assertThat(authorization.permitsHistory(1, history.getId(), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isTrue();
        assertThat(authorization.authorized(
                        history.facts(), receipt(List.of()), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isFalse();
        when(assignments.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(1, job, history.getPracticeId(), 2))
                .thenReturn(Optional.of(ReviewItem.builder()
                        .resultId(history.getId())
                        .jobId(job)
                        .build()));
        when(custody.find(1, List.of(job))).thenReturn(receipt(List.of()));
        assertThat(authorization.permitsHistory(1, history.getId(), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isTrue();
        assertThat(authorization.permits(1, history.getId(), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isFalse();
        assertThat(authorization.permitsHistory(1, history.getId(), SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .isFalse();
        assertThat(authorization.permitsHistory(1, history.getId(), SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isFalse();
        when(source.permits(item, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW)).thenReturn(false);
        assertThat(authorization.permitsHistory(1, history.getId(), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isFalse();
        when(source.permits(item, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW)).thenReturn(true);
        when(removals.removedAccounts(Set.of(7L))).thenReturn(Set.of(7L));
        assertThat(authorization.permitsHistory(1, history.getId(), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isFalse();
        when(removals.removedAccounts(Set.of(7L))).thenReturn(Set.of());
        when(accounts.find(7))
                .thenReturn(Optional.of(
                        new People.AccountView(7, Account.Status.ACTIVE, "Person", AiChoice.NO_AI, null, true)));
        assertThat(authorization.permitsHistory(1, history.getId(), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isFalse();
        when(accounts.find(7))
                .thenReturn(Optional.of(
                        new People.AccountView(7, Account.Status.ACTIVE, "Person", AiChoice.CLOUD, null, true)));
        when(removals.held(Removals.Held.REVIEW_JOB, Set.of(job))).thenReturn(Set.of(job));
        assertThat(authorization.permitsHistory(1, history.getId(), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isFalse();
    }

    /**
     * #5649: an erasure that completed between the custody read and the frozen-selection check cleared its selection. A
     * history row whose custody still names its job is read again by id too, and a deleted one is not served.
     */
    @Test
    void shouldNotServeHistoryWhoseCustodyNamesAJobWhenAnErasureDeletedItAfterTheRead() {
        var history = resultBuilder(result)
                .evidence(json.readTree("{\"citations\":[{\"sourceKind\":\"hephaestus.observation-history\"}]}"))
                .evidenceVersion((short) 0)
                .developerId(7L)
                .reviewId(job)
                .build();
        when(results.findByIdAndWorkspaceId(history.getId(), 1)).thenReturn(Optional.of(history));
        when(accounts.find(7))
                .thenReturn(Optional.of(
                        new People.AccountView(7, Account.Status.ACTIVE, "Person", AiChoice.CLOUD, null, true)));
        when(source.permits(item, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW)).thenReturn(true);
        when(assignments.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(1, job, history.getPracticeId(), 2))
                .thenReturn(Optional.of(ReviewItem.builder()
                        .resultId(history.getId())
                        .jobId(job)
                        .build()));
        when(custody.find(1, List.of(job))).thenReturn(receipt(List.of()));
        assertThat(authorization.permitsHistory(1, history.getId(), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isTrue();

        doReturn(List.of()).when(results).findStoredIds(anyLong(), any());

        assertThat(authorization.permitsHistory(1, history.getId(), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isFalse();
        assertThat(authorization.permitsAllHistory(
                        1, List.of(history.facts()), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isEmpty();
    }

    @Test
    void shouldReadEachRepositoryOncePerReadAndRefuseARemovedOne() {
        var history =
                resultBuilder(result).evidenceVersion((short) 0).reviewId(job).build();
        var purpose = SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW;
        when(results.findByIdAndWorkspaceId(history.getId(), 1)).thenReturn(Optional.of(history));
        when(source.permits(item, purpose)).thenReturn(true);
        when(assignments.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(1, job, history.getPracticeId(), 2))
                .thenReturn(Optional.of(ReviewItem.builder()
                        .resultId(history.getId())
                        .jobId(job)
                        .build()));
        when(custody.find(1, List.of(job)))
                .thenReturn(new HistoryCustody(false, false, List.of(), List.of(9L), List.of(job)));
        when(itemRows.activeRepositoryIds(1, 9)).thenReturn(List.of(2L));
        // Two checks of the same result in one read: the second reuses the first one's repository read.
        assertThat(authorization.asOneRead(
                        1,
                        () -> List.of(
                                authorization.permitsHistory(1, history.getId(), purpose),
                                authorization.permitsHistory(1, history.getId(), purpose))))
                .containsExactly(true, true);
        verify(itemRows, times(1)).activeRepositoryIds(1, 9);

        // A new read asks again, and a removed repository refuses the result.
        when(itemRows.activeRepositoryIds(1, 9)).thenReturn(List.of());
        assertThat(authorization.permitsHistory(1, history.getId(), purpose)).isFalse();
        verify(itemRows, times(2)).activeRepositoryIds(1, 9);
    }

    @Test
    void shouldRetainPrivacyChecksWhenMigratedCustodyIsIncomplete() {
        var history =
                resultBuilder(result).evidenceVersion((short) 0).reviewId(job).build();
        var purpose = SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW;
        when(results.findByIdAndWorkspaceId(history.getId(), 1)).thenReturn(Optional.of(history));
        when(source.permits(item, purpose)).thenReturn(true);
        when(assignments.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(1, job, history.getPracticeId(), 2))
                .thenReturn(Optional.of(ReviewItem.builder()
                        .resultId(history.getId())
                        .jobId(job)
                        .build()));
        var copy = new PersonCopyIdentity("GITHUB", "https://github.com", "native-7", null);
        when(custody.find(1, List.of(job)))
                .thenReturn(new HistoryCustody(false, false, List.of(copy), List.of(), List.of(job)));
        when(people.providers())
                .thenReturn(List.of(new PersonIdentityResolver.Provider(8, "GITHUB", "https://github.com")));
        when(people.accountFor(new PersonIdentity(8, "native-7", null))).thenReturn(Optional.of(7L));
        when(accounts.find(7))
                .thenReturn(Optional.of(
                        new People.AccountView(7, Account.Status.ACTIVE, "Person", AiChoice.CLOUD, null, true)));
        assertThat(authorization.permitsHistory(1, history.getId(), purpose)).isTrue();
        assertThat(authorization.permits(1, history.getId(), purpose)).isFalse();
        when(removals.isRemoved(8, "native-7", null)).thenReturn(true);
        assertThat(authorization.permitsHistory(1, history.getId(), purpose)).isFalse();

        when(custody.find(1, List.of(job)))
                .thenReturn(new HistoryCustody(false, false, List.of(), List.of(9L), List.of(job)));
        assertThat(authorization.permitsHistory(1, history.getId(), purpose)).isFalse();
        when(itemRows.activeRepositoryIds(1, 9)).thenReturn(List.of(2L));
        assertThat(authorization.permitsHistory(1, history.getId(), purpose)).isTrue();

        var copiedJob = UUID.randomUUID();
        when(custody.find(1, List.of(job)))
                .thenReturn(new HistoryCustody(false, false, List.of(), List.of(), List.of(copiedJob)));
        when(removals.held(Removals.Held.REVIEW_JOB, Set.of(copiedJob))).thenReturn(Set.of(copiedJob));
        assertThat(authorization.permitsHistory(1, history.getId(), purpose)).isFalse();
        when(custody.find(1, List.of(job)))
                .thenReturn(new HistoryCustody(false, true, List.of(), List.of(), List.of()));
        assertThat(authorization.permitsHistory(1, history.getId(), purpose)).isFalse();
    }

    @Test
    void shouldNotReadTheHistoryOfADeveloperWhoRefusedIsBlockedOrIsBeingErased() {
        var history = resultBuilder(result)
                .evidenceVersion((short) 0)
                .developerId(7L)
                .reviewId(job)
                .build();
        var purpose = SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW;
        when(results.findByIdAndWorkspaceId(history.getId(), 1)).thenReturn(Optional.of(history));
        when(source.permits(item, purpose)).thenReturn(true);
        when(assignments.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(1, job, history.getPracticeId(), 2))
                .thenReturn(Optional.of(ReviewItem.builder()
                        .resultId(history.getId())
                        .jobId(job)
                        .build()));
        when(custody.find(1, List.of(job))).thenReturn(receipt(List.of()));

        when(accounts.find(7))
                .thenReturn(Optional.of(
                        new People.AccountView(7, Account.Status.ACTIVE, "Person", AiChoice.CLOUD, null, true)));
        assertThat(authorization.permitsHistory(1, history.getId(), purpose)).isTrue();
        for (var refusing : List.of(
                new People.AccountView(7, Account.Status.BLOCKED, "Person", AiChoice.CLOUD, null, true),
                new People.AccountView(7, Account.Status.ACTIVE, "Person", AiChoice.NO_AI, null, true),
                new People.AccountView(7, Account.Status.DELETING, "Person", AiChoice.CLOUD, null, true))) {
            when(accounts.find(7)).thenReturn(Optional.of(refusing));
            assertThat(authorization.permitsHistory(1, history.getId(), purpose))
                    .isFalse();
        }
    }

    @Test
    void shouldRefuseConflictingRetainedCustodyInsteadOfTreatingItAsAbsent() {
        var history =
                resultBuilder(result).evidenceVersion((short) 0).reviewId(job).build();
        when(results.findByIdAndWorkspaceId(history.getId(), 1)).thenReturn(Optional.of(history));
        when(source.permits(item, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW)).thenReturn(true);
        var first = json.createObjectNode().set("custody", json.valueToTree(receipt(List.of())));
        var second = json.createObjectNode()
                .set("custody", json.valueToTree(new HistoryCustody(false, false, List.of(), List.of(), List.of(job))));
        when(assignments.findByWorkspaceIdAndResultIdOrderByReviewIdAscPracticeIdAscItemIdAsc(1, history.getId()))
                .thenReturn(List.of(
                        ReviewItem.builder()
                                .reviewId(UUID.randomUUID())
                                .detail(first)
                                .build(),
                        ReviewItem.builder()
                                .reviewId(UUID.randomUUID())
                                .detail(second)
                                .build()));
        assertThat(authorization.permitsHistory(1, history.getId(), SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isFalse();
    }

    /** A server of the previous release that reuses a result copies its people without the marks. */
    @Test
    void shouldReadTwoRecordsOfAResultAsOneOnlyWhenTheyNameTheSamePeople() {
        var maker = quotedPerson(7);
        var commenter = quotedPerson(9);
        account(7, Account.Status.ACTIVE, AiChoice.CLOUD);
        account(9, Account.Status.ACTIVE, AiChoice.CLOUD);
        var marked = receipt(List.of(maker.named().withMadeChange(true), commenter.withMadeChange(false)));
        var unmarked = receipt(List.of(maker, commenter));

        for (var records : List.of(List.of(marked, unmarked), List.of(unmarked, marked))) {
            retained(records);
            var custody = authorization.custody(result.facts());
            assertThat(custody).isEqualTo(receipt(List.of(maker.withMadeChange(true), commenter)));
            assertThat(custody.tellsWhoMadeTheChange()).isFalse();
            assertThat(authorization.authorized(result.facts(), custody, purpose))
                    .isTrue();
        }

        retained(List.of(marked, receipt(List.of(maker))));
        assertThat(authorization.custody(result.facts()).refused()).isTrue();
    }

    /** The marks of one record are enough for a read, so it does not ask for an erased author of the change. */
    @Test
    void shouldKnowWhoMadeTheChangeWhenOnlyOneOfTwoRecordsMarksItsOnePerson() {
        var maker = quotedPerson(7);
        account(7, Account.Status.ACTIVE, AiChoice.CLOUD);
        Mockito.lenient().when(source.partlyErased(any())).thenReturn(Set.of(item));
        var marked = receipt(List.of(maker.withMadeChange(true)));
        var unmarked = receipt(List.of(maker));

        for (var records : List.of(List.of(marked, unmarked), List.of(unmarked, marked))) {
            retained(records);
            var custody = authorization.custody(result.facts());
            assertThat(custody).isEqualTo(marked);
            assertThat(custody.tellsWhoMadeTheChange()).isTrue();
            assertThat(authorization.authorized(result.facts(), custody, purpose))
                    .isTrue();
        }
    }

    private void retained(List<HistoryCustody> records) {
        when(assignments.findByWorkspaceIdAndResultIdOrderByReviewIdAscPracticeIdAscItemIdAsc(1, result.getId()))
                .thenReturn(records.stream()
                        .map(each -> ReviewItem.builder()
                                .reviewId(UUID.randomUUID())
                                .detail(json.createObjectNode().set("custody", json.valueToTree(each)))
                                .build())
                        .toList());
    }

    /**
     * The developer is checked by name, not only as a copied identity or an item contributor: a current result whose
     * capture copied nobody still closes to AI when its developer refuses.
     */
    @Test
    void shouldRefuseACurrentResultOfADeveloperWhoChoseNoAiIsBlockedOrWasErased() {
        var current = resultBuilder(result).developerId(7L).build();
        var proof = receipt(List.of());
        when(accounts.find(7))
                .thenReturn(Optional.of(
                        new People.AccountView(7, Account.Status.ACTIVE, "Person", AiChoice.CLOUD, null, true)));
        assertThat(authorization.authorized(current.facts(), proof, purpose)).isTrue();
        when(accounts.find(7))
                .thenReturn(Optional.of(
                        new People.AccountView(7, Account.Status.ACTIVE, "Person", AiChoice.NO_AI, null, true)));
        assertThat(authorization.authorized(current.facts(), proof, purpose)).isFalse();
        for (var status : List.of(Account.Status.BLOCKED, Account.Status.DELETING, Account.Status.DELETED)) {
            when(accounts.find(7))
                    .thenReturn(Optional.of(new People.AccountView(7, status, "Person", AiChoice.CLOUD, null, true)));
            assertThat(authorization.authorized(current.facts(), proof, purpose))
                    .isFalse();
        }
        when(accounts.find(7))
                .thenReturn(Optional.of(
                        new People.AccountView(7, Account.Status.ACTIVE, "Person", AiChoice.CLOUD, null, true)));
        when(removals.removedAccounts(Set.of(7L))).thenReturn(Set.of(7L));
        assertThat(authorization.authorized(current.facts(), proof, purpose)).isFalse();
    }

    @Test
    void shouldCountAStandingOfAMemberWhoChoseNoAiWhileEveryProcessingCheckStillRefusesIt() {
        var standingPurpose = SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY;
        when(source.permits(item, standingPurpose)).thenReturn(true);
        when(source.permits(item, standingPurpose, SourceReadAudience.HUMAN_RECORDED_STANDING))
                .thenReturn(true);
        var copy = new PersonCopyIdentity("GITHUB", "https://github.com", "native-7", null);
        when(people.providers())
                .thenReturn(List.of(new PersonIdentityResolver.Provider(8, "GITHUB", "https://github.com")));
        when(people.accountFor(new PersonIdentity(8, "native-7", null))).thenReturn(Optional.of(7L));
        when(accounts.find(7))
                .thenReturn(Optional.of(
                        new People.AccountView(7, Account.Status.ACTIVE, "Person", AiChoice.NO_AI, null, true)));
        var current = resultBuilder(result).reviewId(job).developerId(7L).build();
        var history = resultBuilder(result)
                .id(UUID.randomUUID())
                .evidenceVersion((short) 0)
                .reviewId(job)
                .developerId(7L)
                .build();
        var producer = ReviewItem.builder()
                .workspaceId(1)
                .reviewId(job)
                .practiceId(current.getPracticeId())
                .itemId(2)
                .resultId(current.getId())
                .jobId(job)
                .build();
        // A single check reads its own producer; a read of many reads its reviews' assignments together.
        when(assignments.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(1, job, current.getPracticeId(), 2))
                .thenReturn(Optional.of(producer));
        when(assignments.findByWorkspaceIdAndReviewIdIn(1, List.of(job))).thenReturn(List.of(producer));
        when(custody.find(1, List.of(job))).thenReturn(receipt(List.of(copy)));
        when(results.findByIdAndWorkspaceId(current.getId(), 1)).thenReturn(Optional.of(current));
        when(results.findByIdAndWorkspaceId(history.getId(), 1)).thenReturn(Optional.of(history));

        assertThat(authorization.permitsHumanStanding(1, List.of(current.facts(), history.facts())))
                .containsExactlyInAnyOrder(current.getId(), history.getId());
        // Every AI, history and delivery reader keeps the AI choice.
        assertThat(authorization.permits(1, current.getId(), standingPurpose)).isFalse();
        assertThat(authorization.permitsHistory(1, history.getId(), standingPurpose))
                .isFalse();
        assertThat(authorization.permitsHumanStanding(
                        2,
                        List.of(
                                current.facts(),
                                resultBuilder(current).workspaceId(2).build().facts())))
                .isEmpty();

        when(removals.removedAccounts(Set.of(7L))).thenReturn(Set.of(7L));
        assertThat(authorization.permitsHumanStanding(1, List.of(current.facts(), history.facts())))
                .isEmpty();
        when(removals.removedAccounts(Set.of(7L))).thenReturn(Set.of());
        when(source.permits(item, standingPurpose, SourceReadAudience.HUMAN_RECORDED_STANDING))
                .thenReturn(false);
        assertThat(authorization.permitsHumanStanding(1, List.of(current.facts(), history.facts())))
                .isEmpty();
    }

    @Test
    void shouldAskTheSourceForTheHumanReadOnlyWhenCountingAStanding() {
        var purpose = SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY;
        var history = resultBuilder(result)
                .evidenceVersion((short) 0)
                .reviewId(job)
                .developerId(7L)
                .build();
        when(accounts.find(7))
                .thenReturn(Optional.of(
                        new People.AccountView(7, Account.Status.ACTIVE, "Person", AiChoice.CLOUD, null, true)));
        when(results.findByIdAndWorkspaceId(history.getId(), 1)).thenReturn(Optional.of(history));
        // The source alone decides: it refuses every AI read of the item and permits only the human standing.
        when(source.permits(item, purpose)).thenReturn(false);
        when(source.permits(item, purpose, SourceReadAudience.HUMAN_RECORDED_STANDING))
                .thenReturn(true);

        assertThat(authorization.permitsHumanStanding(1, List.of(history.facts())))
                .containsExactly(history.getId());
        assertThat(authorization.permitsHistory(1, history.getId(), purpose)).isFalse();
        verify(source, never()).permits(item, purpose, SourceReadAudience.PROCESSING);
    }

    @Test
    void shouldAskOnceForAllItemsOfAReadWhichOfThemArePartlyWithheld() {
        var purpose = SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY;
        var audience = SourceReadAudience.HUMAN_RECORDED_STANDING;
        var other = new ItemRef(1, 3, item.kind(), 4L, null, null);
        var open =
                resultBuilder(result).evidenceVersion((short) 0).reviewId(job).build();
        // It names no practice version, so it counts as a result that could read every part.
        var closed =
                resultBuilder(open).id(UUID.randomUUID()).itemId(other.itemId()).build();
        when(items.findAll(eq(1L), any())).thenReturn(Map.of(item.itemId(), item, other.itemId(), other));
        when(source.permits(any(), eq(purpose), eq(audience))).thenReturn(true);
        when(source.partlyWithheld(any(), eq(audience))).thenReturn(Set.of(other));

        assertThat(authorization.permitsHumanStanding(1, List.of(open.facts(), closed.facts())))
                .containsExactly(open.getId());
        verify(source).partlyWithheld(argThat(asked -> Set.copyOf(asked).equals(Set.of(item, other))), eq(audience));
    }

    /**
     * A read of many rows shares its lookups, never its answers. Each row of a batch is admitted exactly when its single
     * check admits it, whatever fence refuses the rows beside it.
     */
    @Test
    void shouldAdmitEachRowOfABatchExactlyWhenItsSingleCheckAdmitsIt() {
        var batch = new Batch();
        var rows = batch.rows();

        var admitted = authorization.permitsAll(1, facts(rows), purpose);
        var checks = authorization.checkAll(1, facts(rows), purpose);
        // The reads of many rows read the items and the capture jobs at once, not one by one.
        verify(items, never()).find(eq(1L), anyLong());
        verify(removals, never()).held(eq(Removals.Held.REVIEW_JOB), argThat(jobs -> jobs.size() == 1));

        assertThat(admitted)
                .isEqualTo(rows.stream()
                        .filter(row -> authorization.permits(1, row.getId(), purpose))
                        .map(Result::getId)
                        .collect(Collectors.toSet()))
                .containsExactlyInAnyOrder(
                        batch.permitted.getId(),
                        batch.alsoPermitted.getId(),
                        batch.quotesNoAi.getId(),
                        batch.quotesBlocked.getId());
        assertThat(checks).doesNotContainKey(batch.foreign.getId());
        assertThat(checks.entrySet().stream()
                        .filter(check -> check.getValue().permitted())
                        .map(Map.Entry::getKey))
                .containsExactlyInAnyOrderElementsOf(admitted);
        rows.stream()
                .filter(row -> row.getWorkspaceId() == 1)
                .forEach(row -> assertThat(
                                Objects.requireNonNull(checks.get(row.getId())).custody())
                        .isEqualTo(authorization.custody(row.facts())));
    }

    /** A read of another workspace inside a read of this one shares none of its lookups. */
    @Test
    void shouldNeverShareTheLookupsOfOneWorkspaceWithARowOfAnother() {
        var batch = new Batch();

        var foreign = authorization.asOneRead(1, () -> {
            assertThat(authorization.permitsAll(1, facts(batch.rows()), purpose))
                    .contains(batch.permitted.getId());
            return authorization.permitsAll(2, List.of(batch.foreign.facts()), purpose);
        });

        // Its work item is the same id, which is permitted in workspace 1, and workspace 2 does not hold it.
        assertThat(foreign).isEmpty();
        verify(items).findAll(eq(2L), any());
    }

    /**
     * Rows with complete custody, each refused by one fence or admitted, beside each other in one read. A single check
     * and a read of many find the same custody, items, people, accounts, jobs and repositories.
     */
    private final class Batch {
        // Declared first: each row below records its custody here as it is built.
        private final Map<UUID, ReviewItem> retained = new HashMap<>();
        final UUID suppressedJob = UUID.randomUUID();
        final Result permitted = row(2, custody(List.of(copy("native-7")), List.of(9L)));
        final Result alsoPermitted = row(2, custody(List.of(copy("native-7")), List.of(9L)));
        final Result jobSuppressed =
                row(2, new HistoryCustody(true, false, List.of(copy("native-7")), List.of(9L), List.of(suppressedJob)));
        final Result personSuppressed = row(2, custody(List.of(copy("native-8")), List.of()));
        final Result accountSuppressed = row(2, custody(List.of(copy("native-9")), List.of()));
        final Result quotesNoAi = row(2, custody(List.of(copy("native-10")), List.of()));
        final Result quotesBlocked = row(2, custody(List.of(copy("native-11")), List.of()));
        final Result quotesErasing = row(2, custody(List.of(copy("native-12")), List.of()));
        final Result aboutNoAi = resultBuilder(row(2, custody(List.of(copy("native-10")), List.of())))
                .developerId(10L)
                .build();
        final Result repositoryRemoved = row(2, custody(List.of(), List.of(10L)));
        final Result repositoryDoubled = row(2, custody(List.of(), List.of(11L)));
        final Result sourceRefused = row(20, custody(List.of(), List.of()));
        final Result itemRemoved = row(21, custody(List.of(), List.of()));
        final Result incomplete = row(2, new HistoryCustody(false, false, List.of(), List.of(), List.of()));
        final Result foreign = resultBuilder(row(2, custody(List.of(), List.of())))
                .workspaceId(2)
                .build();

        Batch() {
            var refusedItem = new ItemRef(1, 20, item.kind(), 4L, null, null);
            Map<Long, ItemRef> workItems = Map.of(2L, item, 20L, refusedItem);
            Mockito.lenient()
                    .when(items.find(eq(1L), anyLong()))
                    .thenAnswer(call -> Optional.ofNullable(workItems.get(call.<Long>getArgument(1))));
            Mockito.lenient().when(items.findAll(eq(1L), any())).thenAnswer(call -> {
                Collection<Long> ids = call.getArgument(1);
                Map<Long, ItemRef> found = new HashMap<>();
                ids.stream().filter(workItems::containsKey).forEach(id -> found.put(id, workItems.get(id)));
                return found;
            });
            when(source.permits(refusedItem, purpose)).thenReturn(false);
            Mockito.lenient().when(itemRows.activeRepositoryIds(1, 9)).thenReturn(List.of(2L));
            Mockito.lenient().when(itemRows.activeRepositoryIds(1, 10)).thenReturn(List.of());
            Mockito.lenient().when(itemRows.activeRepositoryIds(1, 11)).thenReturn(List.of(2L, 20L));
            when(people.providers())
                    .thenReturn(List.of(new PersonIdentityResolver.Provider(8, "GITHUB", "https://github.com")));
            owner("native-7", 7, Account.Status.ACTIVE, AiChoice.CLOUD);
            owner("native-8", 8, Account.Status.ACTIVE, AiChoice.CLOUD);
            owner("native-9", 9, Account.Status.ACTIVE, AiChoice.CLOUD);
            owner("native-10", 10, Account.Status.ACTIVE, AiChoice.NO_AI);
            owner("native-11", 11, Account.Status.BLOCKED, AiChoice.CLOUD);
            owner("native-12", 12, Account.Status.DELETING, AiChoice.CLOUD);
            Mockito.lenient().when(removals.isRemoved(8, "native-8", null)).thenReturn(true);
            Mockito.lenient().when(removals.removedAccounts(Set.of(9L))).thenReturn(Set.of(9L));
            Mockito.lenient()
                    .when(removals.held(eq(Removals.Held.REVIEW_JOB), any()))
                    .thenAnswer(call -> {
                        Collection<UUID> jobs = call.getArgument(1);
                        return jobs.contains(suppressedJob) ? Set.of(suppressedJob) : Set.of();
                    });
            // Custody is retained on each row's assignment, in whichever workspace the row is read.
            Mockito.lenient()
                    .when(assignments.findByWorkspaceIdAndResultIdOrderByReviewIdAscPracticeIdAscItemIdAsc(
                            anyLong(), any(UUID.class)))
                    .thenAnswer(call -> Optional.ofNullable(retained.get(call.<UUID>getArgument(1))).stream()
                            .toList());
            Mockito.lenient()
                    .when(assignments.findByWorkspaceIdAndResultIdInOrderByReviewIdAscPracticeIdAscItemIdAsc(
                            anyLong(), any()))
                    .thenAnswer(call -> call.<Collection<UUID>>getArgument(1).stream()
                            .map(retained::get)
                            .filter(Objects::nonNull)
                            .toList());
            rows().forEach(row -> Mockito.lenient()
                    .when(results.findByIdAndWorkspaceId(row.getId(), row.getWorkspaceId()))
                    .thenReturn(Optional.of(row)));
        }

        List<Result> rows() {
            return List.of(
                    permitted,
                    alsoPermitted,
                    jobSuppressed,
                    personSuppressed,
                    accountSuppressed,
                    quotesNoAi,
                    quotesBlocked,
                    quotesErasing,
                    aboutNoAi,
                    repositoryRemoved,
                    repositoryDoubled,
                    sourceRefused,
                    itemRemoved,
                    incomplete,
                    foreign);
        }

        private Result row(long itemId, HistoryCustody custody) {
            var row = resultBuilder(result)
                    .id(UUID.randomUUID())
                    .reviewId(UUID.randomUUID())
                    .itemId(itemId)
                    .build();
            retained.put(
                    row.getId(),
                    ReviewItem.builder()
                            .workspaceId(1)
                            .reviewId(row.getReviewId())
                            .practiceId(row.getPracticeId())
                            .itemId(itemId)
                            .resultId(row.getId())
                            .detail(json.createObjectNode().set("custody", json.valueToTree(custody)))
                            .build());
            return row;
        }

        private HistoryCustody custody(List<PersonCopyIdentity> copies, List<Long> repositories) {
            return new HistoryCustody(true, false, copies, repositories, List.of(UUID.randomUUID()));
        }

        private PersonCopyIdentity copy(String subject) {
            return new PersonCopyIdentity("GITHUB", "https://github.com", subject, null);
        }

        private void owner(String subject, long accountId, Account.Status status, AiChoice choice) {
            Mockito.lenient()
                    .when(people.accountFor(new PersonIdentity(8, subject, null)))
                    .thenReturn(Optional.of(accountId));
            Mockito.lenient()
                    .when(accounts.find(accountId))
                    .thenReturn(Optional.of(new People.AccountView(accountId, status, "Person", choice, null, true)));
        }
    }

    @Test
    void shouldReadRetainedCustodyWrittenBeforeRefusalWasRecordedSeparately() {
        var retained = json.readValue(
                "{\"complete\":false,\"copiedIdentities\":[],\"repositoryIds\":[],\"sourceJobIds\":[]}",
                HistoryCustody.class);
        assertThat(retained).isEqualTo(new HistoryCustody(false, false, List.of(), List.of(), List.of()));
    }
}
