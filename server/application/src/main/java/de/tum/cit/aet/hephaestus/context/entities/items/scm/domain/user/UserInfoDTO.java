package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmReferences;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** Information about a user from the git provider. */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
@Schema(description = "Information about a user from the git provider")
public record UserInfoDTO(
        @NonNull @Schema(description = "Unique identifier of the user")
        Long id,

        @NonNull @Schema(description = "Login/username of the user")
        String login,

        @NonNull ProviderReference reference) {
    @Nullable
    public static UserInfoDTO fromUser(@Nullable ProviderUser user, ScmReferences.Page page) {
        if (user == null) return null;
        return new UserInfoDTO(
                user.getId(),
                user.getLogin(),
                page.person(
                        user.getServerId(),
                        user.getId(),
                        user.getLogin(),
                        user.getName(),
                        user.getAvatarUrl(),
                        user.getHtmlUrl()));
    }

    public String displayName() {
        return reference instanceof ProviderReference.Visible visible && visible.title() != null
                ? visible.title()
                : login;
    }
}
