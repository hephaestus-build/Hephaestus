package de.tum.cit.aet.hephaestus.platform.security;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * The known written forms of a key, token or password: the one list for everything that masks, removes or refuses them.
 * A secret without a known form, such as a plain password in a sentence, is not found.
 *
 * <p>Each form has two patterns. For a form that is seldom anything else, both are the same. A log line loses what could
 * be a credential, so its mask also hides a short or invented value, and the word after "Basic". A text for people is
 * refused only for a value that looks real: "basic validation", {@code ghp_xxxxxxxxxxxxxxxxxxxx} and
 * {@code ?token=${token}} say what the code does and hold no key. A password in a web address has no form of its own, so
 * there each word counts and only a variable does not.
 */
public enum CredentialForm {
    // The order matters for the masks: "Bearer ghp_…" must lose the whole credential to the first one.
    // Every pattern must take time linear in the text. A pattern that may start a match inside a run of its own
    // characters scans to the run's end from each start position, which takes quadratic time.
    // The masks of a signed token and of a web address therefore start only where such a run starts, skip to its first
    // possible match possessively, and keep the skipped prefix. They mask exactly what the unanchored forms mask: a
    // later start in the same run could only reach the same run end.
    AUTHORIZATION_HEADER(
            "authorization header",
            "(?iU)(Bearer|Basic)\\s+[A-Za-z0-9._~+/=-]+",
            "$1 ***",
            // Encoded ASCII text has a slash only for a question mark, so a path after "Basic" is no value. In a
            // sentence "basic" is an ordinary word, so only the capital letter of the header counts.
            // A name in code, such as OAuth2ResourceServerConfigurer, often has one digit, so a value has two. After
            // the capital letter of the header, one digit is enough for a bearer token.
            "(?U)" + Text.START
                    + "(?:(?:Bearer\\s+(?=[A-Za-z._~+/=-]{0,200}[0-9])"
                    + "|(?i:Bearer)\\s+(?=(?:[A-Za-z._~+/=-]{0,200}[0-9]){2}))[A-Za-z0-9._~+/=-]{16,}"
                    + "|Basic\\s+(?=(?:[A-Za-z+]{0,200}[0-9]){2})[A-Za-z0-9+]{16,}+={0,2}(?![/.]?[A-Za-z0-9/=]))"),
    GITLAB_TOKEN(
            "GitLab token",
            "glpat-[A-Za-z0-9_-]+",
            "glpat-***",
            Text.START + "glpat-" + Text.MIXED + "[A-Za-z0-9_-]{16,}"),
    GITHUB_TOKEN(
            "GitHub token",
            "(github_pat_|gh[pousr]_)[A-Za-z0-9_]+",
            "$1***",
            Text.START + "(?:github_pat_|gh[pousr]_)" + Text.MIXED + "[A-Za-z0-9_]{16,}"),
    SLACK_TOKEN(
            "Slack token",
            "(xox[abeoprs]-|xapp-)[A-Za-z0-9-]+",
            "$1***",
            Text.START + "(?:xox[abeoprs]-|xapp-)" + Text.MIXED + "[A-Za-z0-9-]{10,}"),
    /**
     * A JWT: three base64url segments, the first a JSON header ("eyJ" is "{\"" encoded). In a quoted search pattern a
     * backslash can stand before each dot.
     */
    SIGNED_TOKEN(
            "signed token",
            "(?<![A-Za-z0-9_-])((?:(?!eyJ)[A-Za-z0-9_-])*+)"
                    + "eyJ[A-Za-z0-9_-]++\\\\*+\\.[A-Za-z0-9_-]++\\\\*+\\.[A-Za-z0-9_-]*+",
            "$1***",
            // It starts as the mask does, and for the same reason. The match can so begin with the skipped prefix.
            "(?<![A-Za-z0-9_-])(?:(?!eyJ)[A-Za-z0-9_-])*+"
                    + "eyJ[A-Za-z0-9_-]{8,}+\\\\*+\\.[A-Za-z0-9_-]{8,}+\\\\*+\\.[A-Za-z0-9_-]{8,}+"),
    /** Credentials in a URL's userinfo, as in https://user:secret@host/. "1https://" keeps its "1". */
    PASSWORD_IN_ADDRESS(
            "password in a web address",
            "(?<![a-zA-Z0-9+.-])([0-9+.-]*+[a-zA-Z][a-zA-Z0-9+.-]*+://)[^/\\s:@\"']++:[^/\\s@\"']++@",
            "$1***@",
            "\\b[a-zA-Z][a-zA-Z0-9+.-]{0,30}://[^/\\s:@\"'`$<{*]{1,200}:[^/\\s@\"'`$<{*]{1,200}@"),
    TOKEN_IN_ADDRESS(
            "token in a web address",
            "(?i)([?&](?:token|access_token|refresh_token|client_secret|api_key"
                    + "|X-Amz-Credential|X-Amz-Signature|X-Amz-Security-Token)=)[^&\\s\"']+",
            "$1***",
            "(?i)[?&](?:token|access_token|refresh_token|client_secret|api_key"
                    + "|X-Amz-Credential|X-Amz-Signature|X-Amz-Security-Token)="
                    + "(?=[^&\\s\"'`$<{*]{0,200}[0-9])[^&\\s\"'`$<{*]{8,}"),
    PRIVATE_KEY(
            "private key",
            "-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?(?:-----END [A-Z ]*PRIVATE KEY-----|\\z)",
            "***",
            // The header alone names a file's content. The key is encoded text right after it or on a line below it,
            // where a line can also end as an escape in a string.
            "-----BEGIN [A-Z ]*PRIVATE KEY-----(?:[\\s\\S]{0,200}?(?:[\\r\\n]|\\\\[nr]))?[^A-Za-z0-9/]{0,16}"
                    + "(?=[A-Za-z/+]{0,63}[0-9])[A-Za-z0-9+/]{32,}"
                    + "[\\s\\S]*?(?:-----END [A-Z ]*PRIVATE KEY-----|\\z)"),
    MODEL_PROVIDER_KEY(
            "AI provider key",
            Text.START + "sk-[A-Za-z0-9_-]{16,}",
            "sk-***",
            "(?:(?<![A-Za-z0-9_-])|(?<=\\\\[nrtb]))sk-(?=[A-Za-z_-]*+[0-9])[A-Za-z0-9_-]{16,}"),
    AWS_KEY("AWS access key", Text.START + "A[KS]IA[0-9A-Z]{16}\\b", "***", Text.START + "A[KS]IA[0-9A-Z]{16}\\b"),
    GOOGLE_KEY("Google API key", Text.START + "AIza[A-Za-z0-9_-]{30,}", "***", Text.START + "AIza[A-Za-z0-9_-]{30,}"),
    STRIPE_KEY(
            "Stripe secret key",
            Text.START + "([rs]k_(?:live|test)_)[A-Za-z0-9]{16,}",
            "$1***",
            Text.START + "[rs]k_(?:live|test)_[A-Za-z0-9]{16,}");

    /** The parts that the values of several forms share. An enum constant cannot read a constant of its own enum. */
    private static final class Text {
        /** Not inside a longer word. An escape such as {@code \\n} in a string or {@code \\b} in a search ends it. */
        static final String START = "(?:(?<![A-Za-z0-9])|(?<=\\\\[nrtb]))";

        /** A digit, or both cases: a name in code and a row of one letter have neither. Bounded, so it stays linear. */
        static final String MIXED =
                "(?=[A-Za-z0-9_-]{0,100}[0-9]|[a-z0-9_-]{0,100}[A-Z][A-Z0-9_-]{0,100}[a-z]|[A-Z0-9_-]{0,100}[a-z][a-z0-9_-]{0,100}[A-Z])";
    }

    private final String label;
    private final Pattern mask;
    private final String replacement;
    private final Pattern value;

    CredentialForm(String label, String mask, String replacement, String value) {
        this.label = label;
        this.mask = Pattern.compile(mask);
        this.replacement = replacement;
        this.value = Pattern.compile(value);
    }

    /** What a person or a model may be told about a credential that was found: its kind, never its value. */
    public String label() {
        return label;
    }

    /** Finds what could be a value of this form, also a short or invented one. A log line loses it. */
    public Pattern candidate() {
        return mask;
    }

    /** Finds a value of this form that looks real, in a text for people. */
    public Pattern value() {
        return value;
    }

    /** The first form of which the text holds a value that looks real. */
    public static Optional<CredentialForm> in(String text) {
        return Arrays.stream(values())
                .filter(form -> form.value.matcher(text).find())
                .findFirst();
    }

    /**
     * The text with each value that looks real replaced by a mask, for a text that people read. Unlike {@link #mask}, it
     * leaves the words that only speak about a credential. The text never grows.
     */
    public static String withoutValues(String text) {
        String kept = text;
        for (CredentialForm form : values())
            kept = form.value
                    .matcher(kept)
                    .replaceAll(found -> Matcher.quoteReplacement(
                            form.mask.matcher(found.group()).replaceAll(form.replacement)));
        return kept;
    }

    /** A copy of the JSON value with {@link #withoutValues(String)} of each string in it. The names of fields stay. */
    public static JsonNode withoutValues(JsonNode json) {
        if (json.isString()) return JsonNodeFactory.instance.stringNode(withoutValues(json.asString()));
        if (json.isArray()) {
            var kept = JsonNodeFactory.instance.arrayNode();
            json.forEach(item -> kept.add(withoutValues(item)));
            return kept;
        }
        if (json.isObject()) {
            var kept = JsonNodeFactory.instance.objectNode();
            json.properties().forEach(field -> kept.set(field.getKey(), withoutValues(field.getValue())));
            return kept;
        }
        return json;
    }

    /** A masked value and its matching range in the original text. */
    public record MaskedRange(int start, int end, String replacement) {}

    /** Gives the ranges that may be quoted in masked form without losing their original coordinates. */
    public static List<MaskedRange> maskedRanges(String text) {
        var ranges = new ArrayList<MaskedRange>();
        for (CredentialForm form : values()) {
            var values = form.value.matcher(text);
            while (values.find()) {
                var value = values.group();
                var masked = form.mask.matcher(value).replaceAll(form.replacement);
                if (!value.equals(masked)) ranges.add(new MaskedRange(values.start(), values.end(), masked));
            }
        }
        ranges.sort(Comparator.comparingInt(MaskedRange::start)
                .thenComparing(Comparator.comparingInt(MaskedRange::end).reversed()));
        return ranges;
    }

    /** The text with everything that could be a credential of a known form replaced by a mask, for a log line. */
    public static String mask(String text) {
        String masked = text;
        for (CredentialForm form : values()) masked = form.mask.matcher(masked).replaceAll(form.replacement);
        return masked;
    }
}
