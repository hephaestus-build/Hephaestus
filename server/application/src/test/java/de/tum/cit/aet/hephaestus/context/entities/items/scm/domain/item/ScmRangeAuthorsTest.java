package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ReviewRepositoryPreparer.PreparedReview;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmRangeAuthors.People;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.ToolAddressRules;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.GitContributorQuery;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.GitContributorQuery.AddressLink;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.GitContributorQuery.AddressOwner;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.GitRangeAuthors;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryManager.CommitSignature;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.commit.GitHubCommitAddressRules;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.commit.GitLabCommitAddressRules;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** {@link ScmItemSourceIntegrationTest} proves which stored rows link an address to a person. */
class ScmRangeAuthorsTest extends BaseUnitTest {
    private static final long REPOSITORY = 7;
    private static final long PROVIDER = 3;
    private static final String SHA = "a".repeat(40);
    private static final String BASE = "0".repeat(40);
    private static final String ADA = "ada@example.com";

    private final GitRepositoryManager git = mock(GitRepositoryManager.class);
    private final CommitAuthorResolver resolver = mock(CommitAuthorResolver.class);
    private final List<Link> links = new ArrayList<>();
    private final List<Owner> owners = new ArrayList<>();
    private ScmRangeAuthors authors;

    private record Link(String getSha, String getAddress, Long getUserId) implements AddressLink {}

    private record Owner(String getAddress, Long getUserId) implements AddressOwner {}

    @BeforeEach
    void setUp() {
        var queries = mock(GitContributorQuery.class);
        lenient().when(queries.providerOf(REPOSITORY)).thenReturn(PROVIDER);
        lenient().when(queries.commitLinks(anyLong(), any())).thenAnswer(call -> List.copyOf(links));
        lenient()
                .when(queries.addressOwners(anyLong(), any()))
                .thenAnswer(call -> owners.stream()
                        .filter(owner ->
                                Arrays.asList(call.<String[]>getArgument(1)).contains(owner.getAddress()))
                        .toList());
        var providers = mock(IdentityProviderLookup.class);
        lenient()
                .when(providers.findById(PROVIDER))
                .thenReturn(Optional.of(new IdentityProviderLookup.Provider(
                        PROVIDER, IdentityProviderType.GITHUB, "https://github.com")));
        // Mockito answers 0 for a Long that may be null.
        lenient().when(resolver.resolveByEmail(any(), any(), any())).thenReturn(null);
        authors = new GitRangeAuthors(
                git,
                queries,
                resolver,
                providers,
                List.of(new GitHubCommitAddressRules(), new GitLabCommitAddressRules(), new ToolAddressRules()));
    }

    @Test
    void shouldKnowNobodyWhenTheAddressBelongsToNobody() {
        assertThat(read(signed(ADA, ADA))).isEqualTo(new People(Set.of(), Set.of(), false));
    }

    @Test
    void shouldKnowTheOneOwnerOfAnAddressInAnyCase() {
        owners.add(new Owner(ADA, 11L));

        assertThat(read(signed(ADA.toUpperCase(Locale.ROOT), ADA))).isEqualTo(new People(Set.of(11L), Set.of(), true));
    }

    @Test
    void shouldKnowNobodyWhenTwoPeopleOwnTheAddress() {
        owners.add(new Owner(ADA, 11L));
        owners.add(new Owner(ADA, 22L));

        assertThat(read(signed(ADA, ADA))).isEqualTo(new People(Set.of(), Set.of(), false));
    }

    /** The commit's own link is a fact of the provider, so another owner of the same address does not change it. */
    @Test
    void shouldPreferTheLinkOfTheCommitItselfToAnyOtherOwnerOfTheAddress() {
        links.add(new Link(SHA, ADA, 33L));
        owners.add(new Owner(ADA, 11L));

        assertThat(read(signed(ADA, ADA))).isEqualTo(new People(Set.of(33L), Set.of(), true));
    }

    @Test
    void shouldNotUseTheLinkOfOneCommitForAnother() {
        links.add(new Link(SHA, ADA, 33L));

        assertThat(read(signed(ADA, ADA), new CommitSignature("b".repeat(40), ADA, ADA, "Another")))
                .isEqualTo(new People(Set.of(33L), Set.of(), false));
    }

    @Test
    void shouldKnowTheAccountThatAPrivateAddressHolds() {
        String noreply = "4711+any@users.noreply.github.com";
        when(resolver.resolveByEmail(noreply, PROVIDER, IdentityProviderType.GITHUB))
                .thenReturn(44L);

        assertThat(read(signed(noreply, noreply))).isEqualTo(new People(Set.of(44L), Set.of(), true));
    }

    @ParameterizedTest
    @ValueSource(strings = {"noreply@github.com", "noreply@gitlab.com"})
    void shouldNotAskWhoTheServerIsThatCommitted(String server) {
        owners.add(new Owner(ADA, 11L));

        assertThat(read(signed(ADA, server))).isEqualTo(new People(Set.of(11L), Set.of(), true));
    }

    @ParameterizedTest
    @ValueSource(strings = {"noreply@github.com", "noreply@gitlab.com"})
    void shouldNotKnowAnAuthorWhoTypedTheAddressOfTheServer(String server) {
        assertThat(read(signed(server, server)).complete()).isFalse();
    }

    @ParameterizedTest
    @CsvSource({
        "noreply@anthropic.com, true",
        "Cursoragent@cursor.com, true",
        "175728472+Copilot@users.noreply.github.com, true",
        "198982749+Copilot@users.noreply.github.com, true",
        "223556219+Copilot@users.noreply.github.com, true",
        "1+Copilot@users.noreply.github.com, false",
        "41898282+github-actions[bot]@users.noreply.github.com, true",
        "renovate[bot]@users.noreply.github.com, true",
        "claude@example.com, false",
        "renovate[bot]@users.noreply.github.com.example.com, false",
        "41898282+github-actions-bot@users.noreply.github.com, false"
    })
    void shouldSkipOnlyTheAddressOfAToolOrOfAGitHubApp(String tool, boolean complete) {
        owners.add(new Owner(ADA, 11L));

        assertThat(read(new CommitSignature(SHA, ADA, ADA, "Change\n\nCo-authored-by: Claude Code <" + tool + ">\n")))
                .isEqualTo(new People(Set.of(11L), Set.of(), complete));
    }

    @Test
    void shouldKnowEveryoneWhenAToolIsTheOnlyAuthorOfTheCommit() {
        assertThat(read(signed("noreply@anthropic.com", "noreply@github.com"))).isEqualTo(People.NONE);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Change\n\nCo-authored-by: Bob <bob@example.com>\n",
                "Change\n\nco-AUTHORED-by: Bob <Bob@example.com>",
                "Change\r\n\r\nCo-authored-by: Bob < bob@example.com >\r\n",
                "Change\n\nCo-authored-by: Bob <bob@example.com>\n\nSigned-off-by: Someone\n",
            })
    void shouldAskWhoEachCoAuthorIs(String message) {
        owners.add(new Owner(ADA, 11L));
        var commit = new CommitSignature(SHA, ADA, ADA, message);

        assertThat(read(commit)).isEqualTo(new People(Set.of(11L), Set.of(), false));

        owners.add(new Owner("bob@example.com", 22L));

        assertThat(read(commit)).isEqualTo(new People(Set.of(11L, 22L), Set.of(), true));
    }

    @Test
    void shouldTellWhoOnlyCommittedTheWorkOfOthers() {
        owners.add(new Owner(ADA, 11L));
        links.add(new Link(SHA, "bob@example.com", 22L));

        assertThat(read(signed(ADA, "bob@example.com"))).isEqualTo(new People(Set.of(11L, 22L), Set.of(22L), true));
        assertThat(read(signed("bob@example.com", ADA), new CommitSignature("b".repeat(40), ADA, ADA, "Another")))
                .as("Ada committed one change of Bob, and she wrote another")
                .isEqualTo(new People(Set.of(11L, 22L), Set.of(), true));
        assertThat(read(new CommitSignature(
                        SHA, ADA, "bob@example.com", "Change\n\nCo-authored-by: Bob <bob@example.com>\n")))
                .isEqualTo(new People(Set.of(11L, 22L), Set.of(), true));
        assertThat(read(signed("noreply@anthropic.com", ADA)))
                .as("the change of a tool is the change of its committer")
                .isEqualTo(new People(Set.of(11L), Set.of(), true));
    }

    @Test
    void shouldNotKnowTheAuthorOfACommitWithoutAnAddress() {
        // A profile with an empty address is nobody's address either.
        owners.add(new Owner("", 11L));

        assertThat(read(signed("", ""))).isEqualTo(new People(Set.of(), Set.of(), false));
    }

    @Test
    void shouldReadALongDamagedTrailerInTime() {
        owners.add(new Owner(ADA, 11L));
        var commit = new CommitSignature(SHA, ADA, ADA, "Change\n\nCo-authored-by: Ada <" + "@".repeat(500_000) + "\n");

        assertThat(assertTimeoutPreemptively(Duration.ofSeconds(20), () -> read(commit)))
                .isEqualTo(new People(Set.of(11L), Set.of(), true));
    }

    @Test
    void shouldAskForEveryCommitOfTheRange() {
        owners.add(new Owner(ADA, 11L));

        assertThat(read(signed(ADA, ADA), new CommitSignature("b".repeat(40), ADA, "eve@example.com", "Another")))
                .isEqualTo(new People(Set.of(11L), Set.of(), false));
    }

    private static CommitSignature signed(String author, String committer) {
        return new CommitSignature(SHA, author, committer, "Change");
    }

    private People read(CommitSignature... range) {
        doAnswer(call -> {
                    List.of(range).forEach(call.<Consumer<CommitSignature>>getArgument(3));
                    return null;
                })
                .when(git)
                .forEachCommitSignature(any(), anyString(), anyString(), any());
        return authors.of(new PreparedReview(new RepositoryKey(1L, REPOSITORY), SHA, BASE));
    }
}
