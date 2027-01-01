package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.slack.api.Slack;
import com.slack.api.methods.MethodsClient;
import com.slack.api.methods.SlackApiException;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiPredicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.eclipse.jgit.transport.CredentialItem;
import org.eclipse.jgit.transport.CredentialsProvider;
import org.eclipse.jgit.transport.URIish;
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.asm.ClassReader;
import org.springframework.asm.ClassVisitor;
import org.springframework.asm.MethodVisitor;
import org.springframework.asm.Opcodes;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.RestClient;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

/**
 * Only the client in {@code context.integrations.<tool>.connections.client} calls a provider. It knows the token, the limits and
 * the refusals of a connection, so a call beside it would go out without them. No other class builds or holds a client
 * of an HTTP library or of an SDK, or names a header that carries a token. The rule also holds inside Connections, for
 * the removal of a webhook, the check of a new token and the sign-in of an app. Work runs Git, and only {@code
 * context.connections.integrations.calls} signs it in. No class of ours reads the token back from that sign-in: only JGit does.
 *
 * <p>The rule names no tool, so it holds for a new tool from its first class. The typed clients that a client hands
 * out, {@link HttpGraphQlClient} and {@link MethodsClient}, already have the token. A caller may use them.
 *
 * <p>Limit: a class that uses an SDK that {@link #CLIENTS} does not name is not seen. Add the packages of a new SDK.
 */
class ProviderClientsArchTest extends HephaestusArchitectureTest {

    private static final Pattern CLIENT_FOLDER = Pattern.compile(
            Pattern.quote(BASE_PACKAGE + ".context.integrations.") + "[a-z0-9]+\\.connections\\.client(?:\\..*)?");

    private static final String GIT_SIGN_IN = "context.connections.integrations.calls";

    /** The other calls of this server, by package and with the reason. None uses the connection of a workspace. */
    private static final Map<String, String> BESIDE = Map.of(
            "ai", "calls AI models with the key of the model, and reads the exchange rates of their prices",
            "accounts.sessions.config", "builds the HTTP clients for sign-in",
            "context.connections.integrations.calls.client",
                    "reads the public profile of a person without a workspace token",
            "accounts.signin", "signs a person in with the person's own token",
            "accounts.clients.authorization", "reads the metadata of an OAuth client",
            "platform.runtime", "calls the runtime that runs the job",
            "operations.releases", "asks for the newest release without a token",
            "platform.testmode", "sends to the collector of an evaluation",
            "platform.security.http", "builds transports, and knows no provider and no token",
            "platform.security", "builds a transport that stays off the internal network, and knows no token");

    private static final Pattern CLIENTS = Pattern.compile("(?:"
            + String.join(
                    "|",
                    "org\\.springframework\\.web\\.reactive\\.function\\.client\\.(?:WebClient|ExchangeFunctions?)",
                    "org\\.springframework\\.web\\.client\\.(?:RestClient|RestTemplate|RestOperations)",
                    "org\\.springframework\\.boot\\..+\\.RestTemplateBuilder",
                    "java\\.net\\.(?:http\\..+|(?:Http)?URLConnection)",
                    "javax\\.net\\.ssl\\.HttpsURLConnection",
                    "reactor\\.netty\\.http\\.client\\.HttpClient",
                    "okhttp3\\.(?:OkHttpClient|Interceptor|Request|Call)",
                    "org\\.apache\\.(?:hc\\.client5|http)\\..+",
                    "com\\.slack\\.api\\.(?:Slack|SlackConfig|util\\.http\\..+)",
                    "org\\.kohsuke\\.github\\..+",
                    "org\\.gitlab4j\\..+")
            + ")(?:\\$.+)?");

    /** What sends a request. A class without it that names a header reads a request that arrives, or a log line. */
    private static final Pattern SENDERS = Pattern.compile(
            "org\\.springframework\\.(?:web\\.reactive\\.function\\.client|web\\.client|http\\.client|graphql\\.client)\\..+"
                    + "|com\\.slack\\.api\\..+|okhttp3\\..+");

    private static final Pattern TOKEN_HEADER = Pattern.compile(
            "(?:proxy-)?authorization|(?:[a-z0-9]+-)+token|(?:[a-z0-9]+-)*api-key", Pattern.CASE_INSENSITIVE);

    @Test
    void shouldCallAProviderOnlyInTheClientOfTheProvider() {
        var found = new TreeSet<String>();
        for (JavaClass type : classes) {
            if (!CLIENT_FOLDER.matcher(type.getPackageName()).matches() && !besides(type))
                ownCalls(type).forEach(call -> found.add(type.getName() + " " + call));
            if (!isIn(type, GIT_SIGN_IN)) gitSignIns(type).forEach(call -> found.add(type.getName() + " " + call));
        }
        assertThat(found)
                .as(
                        "each call to a provider goes through its client in context.integrations.<tool>.connections.client, which knows"
                                + " the token and the limits of the connection")
                .isEmpty();
    }

    /**
     * A client gets the longest time of a call once, and ends its attempts and the waits between them in it. A time that
     * the caller sets beside it ends the call from outside, so the client cannot count it. The two can also differ.
     */
    @Test
    void shouldGiveTheTimeOfACallOnlyToTheClient() {
        var found = new TreeSet<String>();
        for (JavaClass type : classes) {
            if (!CLIENT_FOLDER.matcher(type.getPackageName()).matches()) found.addAll(secondTimes(type));
        }
        assertThat(found)
                .as("give the time to the client: forScope(workspaceId, longest), and wait with block()")
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(classes = {BlocksForATime.class, EndsTheAnswer.class, EndsAnAnswerThatItGets.class})
    void shouldSeeEachFormOfASecondTime(Class<?> form) {
        assertThat(secondTimes(imported(form))).isNotEmpty();
    }

    @Test
    void shouldAllowACallWithOneTime() {
        assertThat(secondTimes(imported(UsesTheTypedClients.class))).isEmpty();
    }

    @Test
    void shouldLeaveTheSignInOfGitUnread() {
        assertThat(classes.stream()
                        .filter(ProviderClientsArchTest::readsAGitSignIn)
                        .map(JavaClass::getName))
                .as("give the sign-in to JGit: no class of ours reads the token from it")
                .isEmpty();
    }

    @Test
    void shouldNameNoPackageThatMakesNoCallOfItsOwn() {
        assertThat(BESIDE.keySet().stream()
                        .filter(name -> classes.stream()
                                .filter(type -> isIn(type, name))
                                .allMatch(type -> ownCalls(type).isEmpty())))
                .as("remove these packages from BESIDE")
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            classes = {
                HoldsAClient.class,
                BuildsAClient.class,
                NamesAHeader.class,
                NamesTheHeaderOfOneTool.class,
                SetsABearerToken.class,
                BuildsAnSdk.class,
                GivesAnSdkAToken.class,
            })
    void shouldSeeEachFormOfAnOwnCall(Class<?> form) {
        assertThat(ownCalls(imported(form))).isNotEmpty();
    }

    @Test
    void shouldSeeAnOwnSignInOfGit() {
        assertThat(gitSignIns(imported(SignsGitIn.class))).isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(classes = {ReadsAGitSignIn.class, ReadsAListFromAGitSignIn.class, RefersToAGitSignIn.class})
    void shouldSeeEachFormOfAReadSignInOfGit(Class<?> form) {
        assertThat(readsAGitSignIn(imported(form))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(classes = {ReadsARefusal.class, ReadsAnIncomingHeader.class, UsesTheTypedClients.class})
    void shouldAllowWhatSendsNothingOfItsOwn(Class<?> form) {
        assertThat(ownCalls(imported(form))).isEmpty();
    }

    private static boolean besides(JavaClass type) {
        return BESIDE.keySet().stream().anyMatch(name -> isIn(type, name));
    }

    private static boolean isIn(JavaClass type, String name) {
        return resideInAPackage(BASE_PACKAGE + "." + name + "..").test(type);
    }

    private static JavaClass imported(Class<?> form) {
        return new ClassFileImporter().importClasses(form).get(form);
    }

    private static Set<String> ownCalls(JavaClass type) {
        Set<String> used = type.getDirectDependenciesFromSelf().stream()
                .map(dependency ->
                        dependency.getTargetClass().getBaseComponentType().getName())
                .collect(Collectors.toSet());
        var found = new TreeSet<String>();
        used.stream().filter(name -> CLIENTS.matcher(name).matches()).forEach(name -> found.add("uses " + name));
        type.getMethodCallsFromSelf().stream()
                .filter(call -> (call.getTargetOwner().isAssignableTo(HttpHeaders.class)
                                && Set.of("setBearerAuth", "setBasicAuth").contains(call.getName()))
                        || (call.getTargetOwner().getPackageName().startsWith("com.slack.api.")
                                && call.getName().equals("token")))
                .forEach(call -> found.add("sets a token with " + call.getName()));
        if (used.stream().anyMatch(name -> SENDERS.matcher(name).matches()))
            texts(type).stream()
                    .filter(text -> TOKEN_HEADER.matcher(text).matches())
                    .forEach(text -> found.add("names the header " + text));
        return found;
    }

    /** Only a method that sends a GraphQL call or gets its answer: another {@code Mono} can need a time of its own. */
    private static Set<String> secondTimes(JavaClass type) {
        return type.getCodeUnits().stream()
                .filter(method -> method.getMethodCallsFromSelf().stream()
                                .anyMatch(call -> call.getTargetOwner().isAssignableTo(GraphQlClient.RequestSpec.class)
                                        && call.getName().startsWith("execute"))
                        || method.getParameters().stream()
                                .flatMap(parameter -> parameter.getType().getAllInvolvedRawTypes().stream())
                                .anyMatch(involved -> involved.isEquivalentTo(ClientGraphQlResponse.class)))
                .flatMap(method -> method.getMethodCallsFromSelf().stream())
                .filter(call -> call.getTargetOwner().isAssignableTo(Mono.class))
                .filter(call -> call.getName().startsWith("timeout")
                        || (call.getName().startsWith("block")
                                && !call.getTarget().getRawParameterTypes().isEmpty()))
                .map(call -> call.getOrigin().getFullName() + " " + call.getName())
                .collect(Collectors.toSet());
    }

    private static Set<String> gitSignIns(JavaClass type) {
        return type.getConstructorCallsFromSelf().stream()
                .map(call -> call.getTargetOwner())
                .filter(owner -> owner.isAssignableTo(CredentialsProvider.class))
                .map(owner -> "signs Git in with " + owner.getName())
                .collect(Collectors.toSet());
    }

    private static boolean readsAGitSignIn(JavaClass type) {
        return Stream.concat(type.getMethodCallsFromSelf().stream(), type.getMethodReferencesFromSelf().stream())
                .anyMatch(access -> access.getName().equals("get")
                        && access.getTargetOwner().isAssignableTo(CredentialsProvider.class));
    }

    /** The compiler copies a constant such as {@code HttpHeaders.AUTHORIZATION}, so only its text shows the use. */
    private static Set<String> texts(JavaClass type) {
        var found = new TreeSet<String>();
        try (InputStream in = type.getSource().orElseThrow().getUri().toURL().openStream()) {
            new ClassReader(in)
                    .accept(
                            new ClassVisitor(Opcodes.ASM9) {
                                @Override
                                public MethodVisitor visitMethod(
                                        int access,
                                        String name,
                                        String descriptor,
                                        @Nullable String signature,
                                        String @Nullable [] exceptions) {
                                    return new MethodVisitor(Opcodes.ASM9) {
                                        @Override
                                        public void visitLdcInsn(Object value) {
                                            if (value instanceof String text) found.add(text);
                                        }
                                    };
                                }
                            },
                            ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return found;
    }

    // Read as bytecode only. A private class would make each method an unused one for the compiler.

    record HoldsAClient(WebClient http) {}

    static final class BuildsAClient {
        static Object build(RestClient.Builder builder) {
            return builder.build();
        }
    }

    static final class NamesAHeader {
        static HttpGraphQlClient sign(HttpGraphQlClient client, String token) {
            return client.mutate()
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .build();
        }
    }

    static final class NamesTheHeaderOfOneTool {
        static ClientRequest sign(ClientRequest request, String token) {
            return ClientRequest.from(request).header("X-Figma-Token", token).build();
        }
    }

    static final class SetsABearerToken {
        static void sign(HttpHeaders headers, String token) {
            headers.setBearerAuth(token);
        }
    }

    static final class SignsGitIn {
        static CredentialsProvider signIn(String token) {
            return new UsernamePasswordCredentialsProvider("oauth2", token);
        }
    }

    static final class ReadsAGitSignIn {
        static boolean read(UsernamePasswordCredentialsProvider signIn, CredentialItem.Password token) {
            return signIn.get(new URIish(), token);
        }
    }

    static final class ReadsAListFromAGitSignIn {
        static boolean read(CredentialsProvider signIn, CredentialItem.Password token) {
            return signIn.get(new URIish(), List.of(token));
        }
    }

    static final class RefersToAGitSignIn {
        static BiPredicate<URIish, List<CredentialItem>> read(CredentialsProvider signIn) {
            return signIn::get;
        }
    }

    static final class BuildsAnSdk {
        static MethodsClient build(String token) {
            return Slack.getInstance().methods(token);
        }
    }

    static final class GivesAnSdkAToken {
        static void send(MethodsClient slack, String token) throws IOException, SlackApiException {
            slack.authTest(request -> request.token(token));
        }
    }

    static final class BlocksForATime {
        static @Nullable Object read(GraphQlClient client) {
            return client.document("{ viewer { login } }").execute().block(Duration.ofSeconds(15));
        }
    }

    static final class EndsTheAnswer {
        static Mono<Object> read(GraphQlClient client) {
            return Mono.defer(() -> client.document("{ viewer { login } }").execute())
                    .timeout(Duration.ofSeconds(15))
                    .cast(Object.class);
        }
    }

    static final class EndsAnAnswerThatItGets {
        static @Nullable Object read(Mono<ClientGraphQlResponse> answer) {
            return answer.block(Duration.ofSeconds(15));
        }
    }

    static final class ReadsARefusal {
        static boolean refused(WebClientResponseException answer) {
            return answer.getStatusCode().value() == 401;
        }
    }

    static final class ReadsAnIncomingHeader {
        static @Nullable String secret(HttpServletRequest request) {
            return request.getHeader("X-Gitlab-Token");
        }
    }

    static final class UsesTheTypedClients {
        static Object read(HttpGraphQlClient gitlab, MethodsClient slack) throws IOException, SlackApiException {
            return Set.of(
                    gitlab.document("{ currentUser { id } }").execute(),
                    slack.authTest(request -> request),
                    URI.create("https://example.test/authorization"));
        }
    }
}
