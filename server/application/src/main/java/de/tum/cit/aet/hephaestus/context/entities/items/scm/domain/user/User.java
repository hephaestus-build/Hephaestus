package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonValue;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.BaseGitServiceEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.util.Locale;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.hibernate.annotations.DynamicUpdate;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Represents a Git provider user (GitHub user, bot, or organization).
 * <p>
 * Users are the actors in the git provider domain—they author issues, PRs, comments,
 * and reviews. This entity serves as a denormalized cache of user data from the Git
 * provider API, identified by the provider's database ID.
 */
@Entity
// An update names only the columns it changes. The erasure trigger runs BEFORE UPDATE, and an UPDATE that names a key
// column then locks the row FOR UPDATE, which blocks every foreign-key write that references the person until commit.
@DynamicUpdate
// Unique constraint on LOWER(login) is managed by Liquibase (functional index — not expressible in JPA).
@Table(
        name = "\"user\"",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uq_user_provider_native_id",
                    columnNames = {"server_id", "native_id"}),
        })
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
public class User extends BaseGitServiceEntity {

    @NonNull
    private String login;

    @NonNull
    private String avatarUrl;

    @Nullable
    // Display name from Git provider; null until populated by API sync.
    // DTOs fall back to login for display when this is null.
    private String name;

    private String email;

    @NonNull
    private String htmlUrl;

    @NonNull
    @Enumerated(EnumType.STRING)
    private Type type;

    @JsonFormat(with = JsonFormat.Feature.ACCEPT_CASE_INSENSITIVE_VALUES)
    public enum Type {
        USER,
        ORGANIZATION,
        BOT;

        @JsonCreator
        public static @Nullable Type fromString(@Nullable String value) {
            if (value == null) {
                return null;
            }
            return Type.valueOf(value.toUpperCase(Locale.ROOT));
        }

        @JsonValue
        public String toValue() {
            return name();
        }
    }
}
