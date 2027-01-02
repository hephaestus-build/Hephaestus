package de.tum.cit.aet.hephaestus.mentoring.privacy.adapter;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipWorkspaces;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecordedScmWork;
import de.tum.cit.aet.hephaestus.mentoring.conversations.adapter.CopiedIdentityMatch;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SourceItems;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.BoardReviewRequesters;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * The parameters that a copying store binds beyond those of every store. {@code :copies} holds the person's exact
 * provider identities that {@link CopiedIdentityMatch} compares. {@code :activeWorkspaces} holds the workspaces where
 * the person has a membership, also one that they left, and the workspaces that hold an item of their sources. Each
 * source owner declares the item kinds of its sources. {@code :boardReviews} holds the board reviews that the
 * person asked for. {@code :names} holds a pattern for each name of the person, which finds it in {@link SearchedText}.
 * {@code :mentions} holds a pattern for each name that also tells who is meant in work where the person has no part: a
 * name of several words, or one word after an {@code @}. {@code :personItems} holds the items of the person's sources.
 *
 * <p>A store binds them in each workspace that it visits, so each of them holds only what that workspace shows.
 */
@Component
@ConditionalOnServerRole
public class PersonBindings {
    private static final Pattern WHITE_SPACE = Pattern.compile("\\s+");
    private static final Pattern METACHARACTER = Pattern.compile("[\\\\^$.|?*+()\\[\\]{}]");

    private final PersonIdentityResolver identities;
    private final AccountMembershipWorkspaces memberships;
    private final SourceItems items;
    private final BoardReviewRequesters boardReviews;
    private final RecordedScmWork work;

    public PersonBindings(
            PersonIdentityResolver identities,
            AccountMembershipWorkspaces memberships,
            SourceItems items,
            BoardReviewRequesters boardReviews,
            RecordedScmWork work) {
        this.identities = identities;
        this.memberships = memberships;
        this.items = items;
        this.boardReviews = boardReviews;
        this.work = work;
    }

    PersonIdentityResolver identities() {
        return identities;
    }

    Map<String, Object> of(PersonScope person, ObjectMapper mapper) {
        var matches = items.find(person.scmArtifactIds(), person.conversationIds(), person.outlineDocumentIds());
        var bindings = new HashMap<>(JdbcPersonDataStore.parameters(person, mapper));
        bindings.put(
                "copies",
                mapper.writeValueAsString(CapturedPersonDataContributor.copiedIdentities(person, identities)));
        bindings.put(
                "activeWorkspaces",
                new SqlArrayValue("bigint", activeWorkspaces(person, matches).toArray()));
        bindings.put(
                "boardReviews", new SqlArrayValue("uuid", boardReviews(person).toArray()));
        bindings.put(
                "names",
                new SqlArrayValue(
                        "text",
                        person.names().stream().map(PersonBindings::asWord).toArray()));
        bindings.put(
                "mentions",
                new SqlArrayValue(
                        "text",
                        person.names().stream()
                                .map(name -> WHITE_SPACE.matcher(name.strip()).find() ? name : "@" + name)
                                .map(PersonBindings::asWord)
                                .toArray()));
        bindings.put(
                "personItems",
                new SqlArrayValue(
                        "bigint",
                        matches.stream()
                                .filter(SourceItems.Match::direct)
                                .map(SourceItems.Match::itemId)
                                .toArray()));
        return bindings;
    }

    Map<String, Object> forTrials(PersonScope person, ObjectMapper mapper) {
        var parameters = of(person, mapper);
        parameters.put(
                "repositories",
                new SqlArrayValue("bigint", work.commitRepositoriesOf(person).toArray()));
        return parameters;
    }

    /** The board reviews that the person asked for: their results name nobody. */
    List<UUID> boardReviews(PersonScope person) {
        Long account = person.accountId();
        return account == null ? List.of() : boardReviews.reviewsOf(account);
    }

    /**
     * The name as a word, also with the {@code s} of a genitive. Only an ASCII letter or digit beside it makes it a part
     * of a longer word: some scripts write no spaces, and Markdown puts an underscore beside a word. A run of white space
     * is one space, as in {@link SearchedText#holds}.
     */
    private static String asWord(String name) {
        String spaced = WHITE_SPACE.matcher(name).replaceAll(" ");
        return "(^|[^a-z0-9])" + METACHARACTER.matcher(spaced).replaceAll("\\\\$0") + "s?($|[^a-z0-9])";
    }

    private List<Long> activeWorkspaces(PersonScope person, List<SourceItems.Match> matches) {
        var workspaces = new TreeSet<Long>();
        Long account = person.accountId();
        if (account != null) workspaces.addAll(memberships.membershipWorkspaceIds(account));
        matches.forEach(match -> workspaces.add(match.workspaceId()));
        return List.copyOf(workspaces);
    }
}
