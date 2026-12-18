package de.tum.cit.aet.hephaestus.accounts.core.auth.oauth;

import java.util.List;
import java.util.Map;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;

/** Only the subject belongs in the attributes that Spring can log or serialize. */
public final class LinkedAccountPrincipal extends DefaultOAuth2User {
    private static final long serialVersionUID = 1L;
    final transient String confirmation;

    public LinkedAccountPrincipal(String id, String handle) {
        super(List.of(new SimpleGrantedAuthority("OAUTH2_USER")), Map.of("id", id), "id");
        confirmation = handle;
    }
}
