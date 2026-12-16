package de.tum.cit.aet.hephaestus.core.auth.oauth;

import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;

/** Only the subject belongs in the attributes that Spring can log or serialize. */
public final class FigmaPrincipal extends DefaultOAuth2User {
    private static final long serialVersionUID = 1L;
    final transient String confirmation;

    public FigmaPrincipal(String id, @Nullable String handle) {
        super(List.of(new SimpleGrantedAuthority("OAUTH2_USER")), Map.of("id", id), "id");
        confirmation = handle == null || handle.isBlank() ? "Figma account" : handle;
    }
}
