package de.tum.cit.aet.hephaestus.context.queries.activity.overview;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.place.ScmPlaces;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader.Person;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Source;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.WorkItemRowRepository.Admitted;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.WorkItemRowDTO.PersonRefDTO;
import de.tum.cit.aet.hephaestus.context.queries.people.PersonKeys;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The people behind the stored users of source-control work, as one reader may see them. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class WorkItemPeople {
    private static final Pattern MEMBER = Pattern.compile("member[.]([1-9][0-9]{0,17})");
    private static final Pattern ACCOUNT = Pattern.compile("[a-z]+[.]account[.]([1-9][0-9]{0,17})");

    private final ScmPlaces accounts;
    private final PersonKeys keys;

    /**
     * The stored users that these keys name. A name can be hidden or unlinked at any time, so the snapshot that selects
     * the work also decides whose accounts a key names. The key only proposes them.
     */
    Set<Long> users(Admitted reader, Set<String> asked) {
        var proposed = new HashSet<>(accounts.linked(reader.workspaceId(), numbers(MEMBER, asked)));
        proposed.addAll(numbers(ACCOUNT, asked));
        return keysOf(reader, of(reader, proposed)).entrySet().stream()
                .filter(entry -> asked.contains(entry.getValue()))
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());
    }

    /** Those of these users whom the reader may see under a name with these words, as a list shows it. */
    Set<Long> named(Admitted reader, Set<Long> users, String words) {
        var accounts = of(reader, users);
        return keysOf(reader, accounts).keySet().stream()
                .filter(user -> {
                    var reference = Objects.requireNonNull(accounts.get(user)).reference();
                    return Stream.of(reference.title(), reference.nativeLabel())
                            .anyMatch(name -> name != null
                                    && name.toLowerCase(Locale.ROOT).contains(words));
                })
                .collect(Collectors.toSet());
    }

    /** A person as a list names them, by the words of one account. */
    static PersonRefDTO ref(String key, Person account) {
        var reference = account.reference();
        return new PersonRefDTO(
                key,
                Objects.requireNonNullElse(
                        reference.title(), Objects.requireNonNullElse(reference.nativeLabel(), reference.id())),
                reference.avatarUrl(),
                reference);
    }

    private static Set<Long> numbers(Pattern form, Set<String> keys) {
        return keys.stream()
                .map(form::matcher)
                .filter(Matcher::matches)
                .map(key -> Long.valueOf(key.group(1)))
                .collect(Collectors.toSet());
    }

    /** The accounts behind these users for their keys and facts, which are the same on each connection. */
    Map<Long, Person> of(Admitted reader, Set<Long> users) {
        return anyConnection(byConnection(
                reader,
                reader.grants().keySet().stream()
                        .map(Source::connectionId)
                        .distinct()
                        .collect(Collectors.toMap(Function.identity(), ignored -> users))));
    }

    Map<Long, Map<Long, Person>> byConnection(Admitted reader, Map<Long, Set<Long>> users) {
        return accounts.accounts(reader.workspaceId(), reader.accountId(), users);
    }

    static Map<Long, Person> anyConnection(Map<Long, Map<Long, Person>> byConnection) {
        var result = new HashMap<Long, Person>();
        byConnection.values().forEach(result::putAll);
        return result;
    }

    /** The key of each user whom the reader may see. */
    Map<Long, String> keysOf(Admitted reader, Map<Long, Person> people) {
        var standing = keys.standing(reader.workspaceId(), people.values(), reader.accountId());
        var result = new HashMap<Long, String>();
        people.forEach((user, account) -> {
            var key = standing.key(account);
            if (key != null) result.put(user, key);
        });
        return result;
    }
}
