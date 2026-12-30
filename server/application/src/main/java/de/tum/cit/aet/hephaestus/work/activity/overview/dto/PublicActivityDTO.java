package de.tum.cit.aet.hephaestus.work.activity.overview.dto;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** The public contract excludes account details, teams, automation and private activity. */
public record PublicActivityDTO(
        @NonNull String workspaceName,

        @Schema(description = "The source-control provider the repositories and people belong to") @Nullable
        IdentityProviderType providerType,

        @Schema(requiredMode = RequiredMode.REQUIRED) boolean allowSearchEngines,
        @NonNull Instant from,
        @NonNull Instant to,
        @NonNull List<PublicActivityPersonDTO> people,
        @NonNull ActivityCoverageDTO coverage,
        @NonNull PublicActivityHighlightsDTO highlights,
        @NonNull List<PublicActivityRepositoryDTO> repositories) {
    public static PublicActivityDTO from(
            String workspaceName,
            @Nullable IdentityProviderType providerType,
            boolean allowSearchEngines,
            ActivityPeopleDTO activity) {
        Map<Long, String> loginsById = activity.highlights().firstContributors().isEmpty()
                ? Map.of()
                : activity.people().stream()
                        .collect(Collectors.toMap(
                                row -> row.person().id(), row -> row.person().login()));
        return new PublicActivityDTO(
                workspaceName,
                providerType,
                allowSearchEngines,
                activity.from(),
                activity.to(),
                activity.people().stream().map(PublicActivityPersonDTO::from).toList(),
                activity.coverage(),
                new PublicActivityHighlightsDTO(
                        logins(loginsById, activity.highlights().firstContributors())),
                activity.repositories().stream()
                        .map(repository -> new PublicActivityRepositoryDTO(repository.key(), repository.reference()))
                        .toList());
    }

    private static List<String> logins(Map<Long, String> loginsById, List<Long> ids) {
        return ids.stream()
                .map(id -> Objects.requireNonNull(loginsById.get(id)))
                .toList();
    }

    public record PublicActivityHighlightsDTO(@NonNull List<String> firstContributors) {}

    private static boolean published(ProviderReference.Origin origin) {
        return origin.host() != null && origin.sourceKey().matches("public:[0-9a-f]{64}");
    }

    static ProviderReference personReference(String login, ProviderReference reference) {
        if (!(reference instanceof ProviderReference.Visible person)
                || !"AVAILABLE".equals(person.availability())
                || !published(person.origin())) return ProviderReference.UNAVAILABLE;
        return person.origin().person(login, login, person.title(), person.avatarUrl(), person.url());
    }

    public record PublicActivityRepositoryDTO(
            @NonNull String key, @NonNull ProviderReference reference) {
        public PublicActivityRepositoryDTO {
            if (reference instanceof ProviderReference.Visible repository
                    && "AVAILABLE".equals(repository.availability())
                    && published(repository.origin())
                    && key.equals(repository.path())) {
                reference = new ProviderReference.Visible(
                        "AVAILABLE",
                        key,
                        repository.kind(),
                        repository.origin(),
                        repository.noun(),
                        null,
                        repository.title(),
                        key,
                        null,
                        null,
                        null,
                        null,
                        null);
            } else reference = ProviderReference.UNAVAILABLE;
        }
    }

    public record PublicActivityPersonDTO(
            @NonNull String login,
            @NonNull ProviderReference reference,
            @NonNull PublicActivityCountsDTO counts,
            @Nullable Instant firstContributionAt,
            @NonNull List<ActivitySparklineWeekDTO> weeks) {
        static PublicActivityPersonDTO from(ActivityPersonDTO row) {
            var person = row.person();
            var counts = row.counts();
            return new PublicActivityPersonDTO(
                    person.login(),
                    personReference(person.login(), person.reference()),
                    PublicActivityCountsDTO.from(counts),
                    row.firstContributionAt(),
                    row.weeks());
        }
    }

    public record PublicActivityCountsDTO(
            @Schema(requiredMode = RequiredMode.REQUIRED) long contributions,
            @Schema(requiredMode = RequiredMode.REQUIRED) long pullRequestsOpened,
            @Schema(requiredMode = RequiredMode.REQUIRED) long pullRequestsMerged,
            @Schema(requiredMode = RequiredMode.REQUIRED) long pullRequestsReviewed,

            @Schema(requiredMode = RequiredMode.REQUIRED) long peopleHelped,

            @Schema(requiredMode = RequiredMode.REQUIRED) long issuesOpened,
            @Schema(requiredMode = RequiredMode.REQUIRED) long activeWeeks) {
        public static PublicActivityCountsDTO from(ActivityCountsDTO counts) {
            return new PublicActivityCountsDTO(
                    counts.contributions(),
                    counts.pullRequestsOpened(),
                    counts.pullRequestsMerged(),
                    counts.pullRequestsReviewed(),
                    counts.peopleHelped(),
                    counts.issuesOpened(),
                    counts.activeWeeks());
        }
    }
}
