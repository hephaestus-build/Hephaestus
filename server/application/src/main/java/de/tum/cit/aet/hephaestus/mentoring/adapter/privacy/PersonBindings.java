package de.tum.cit.aet.hephaestus.mentoring.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipWorkspaces;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.mentoring.adapter.CopiedIdentityMatch;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardReviewRequesters;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.spi.PersonSourceScope;
import de.tum.cit.aet.hephaestus.work.spi.RecordedScmWork;
import de.tum.cit.aet.hephaestus.work.spi.SourcePeople;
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
 */
@Component
@ConditionalOnServerRole
public class PersonBindings {
    private static final Pattern WHITE_SPACE = Pattern.compile("\\s+");
    private static final Pattern METACHARACTER = Pattern.compile("[\\\\^$.|?*+()\\[\\]{}]");

    private final PersonIdentityResolver identities;
    private final AccountMembershipWorkspaces memberships;
    private final ItemIndexService items;
    private final List<SourcePeople> sources;
    private final BoardReviewRequesters boardReviews;
    private final RecordedScmWork work;

    public PersonBindings(
            PersonIdentityResolver identities,
            AccountMembershipWorkspaces memberships,
            ItemIndexService items,
            List<SourcePeople> sources,
            BoardReviewRequesters boardReviews,
            RecordedScmWork work) {
        this.identities = identities;
        this.memberships = memberships;
        this.items = items;
        this.sources = List.copyOf(sources);
        this.boardReviews = boardReviews;
        this.work = work;
    }

    PersonIdentityResolver identities() {
        return identities;
    }

    Map<String, Object> of(PersonScope person, ObjectMapper mapper) {
        var bindings = new HashMap<>(JdbcPersonDataStore.parameters(person, mapper));
        bindings.put(
                "copies",
                mapper.writeValueAsString(CapturedPersonDataContributor.copiedIdentities(person, identities)));
        bindings.put(
                "activeWorkspaces",
                new SqlArrayValue("bigint", activeWorkspaces(person).toArray()));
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
                "personItems", new SqlArrayValue("bigint", sourceItems(person).toArray()));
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

    private List<Long> activeWorkspaces(PersonScope person) {
        var workspaces = new TreeSet<Long>();
        Long account = person.accountId();
        if (account != null) workspaces.addAll(memberships.membershipWorkspaceIds(account));
        for (var source : sources)
            workspaces.addAll(items.workspacesWithSources(source.itemKinds(), sourceIds(source.scope(), person)));
        return List.copyOf(workspaces);
    }

    /** The item of a document is found only with its connection, which the person's scope does not hold. */
    private List<Long> sourceItems(PersonScope person) {
        var found = new TreeSet<Long>();
        for (var source : sources) {
            var ids = sourceIds(source.scope(), person);
            var wanted = source.itemKinds().stream()
                    .flatMap(kind -> ids.stream().map(id -> new ItemIndexService.Source(kind, id)))
                    .toList();
            for (long workspace : items.workspacesWithSources(source.itemKinds(), ids))
                found.addAll(items.idsOfSources(workspace, wanted).keySet());
        }
        return List.copyOf(found);
    }

    private static List<Long> sourceIds(PersonSourceScope scope, PersonScope person) {
        return switch (scope) {
            case SCM_SOURCES -> person.scmArtifactIds();
            case CONVERSATIONS -> person.conversationIds();
            case DOCUMENTS -> person.outlineDocumentIds();
            // Hephaestus holds nothing about captured work, and the owner's membership names its workspace.
            case CAPTURED_WORK -> List.of();
        };
    }
}
