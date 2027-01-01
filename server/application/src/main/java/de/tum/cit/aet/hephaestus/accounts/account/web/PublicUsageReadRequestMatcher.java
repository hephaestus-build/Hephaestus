package de.tum.cit.aet.hephaestus.accounts.account.web;

import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import java.util.stream.Stream;
import org.springframework.http.HttpMethod;
import org.springframework.modulith.NamedInterface;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/** The anonymous read of the public usage page: GET and HEAD share public access, cookie-free CSRF and one rate limit. */
@NamedInterface("public-usage-reads")
public final class PublicUsageReadRequestMatcher {
    public static final RequestMatcher MATCHER = new OrRequestMatcher(Stream.of(HttpMethod.GET, HttpMethod.HEAD)
            .<RequestMatcher>map(method -> ApiPath.matchers().matcher(method, "/public/usage"))
            .toList());

    private PublicUsageReadRequestMatcher() {}
}
