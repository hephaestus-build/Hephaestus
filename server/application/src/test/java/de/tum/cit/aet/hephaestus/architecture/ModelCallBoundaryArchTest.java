package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.AccessTarget;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaCodeUnitAccess;
import com.tngtech.archunit.core.domain.JavaMethodReference;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import de.tum.cit.aet.hephaestus.ai.budgets.runtime.KeyReaderBesideThePayments;
import de.tum.cit.aet.hephaestus.ai.budgets.runtime.ModelPermission;
import de.tum.cit.aet.hephaestus.ai.budgets.runtime.RuntimePayments;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelResolver;
import de.tum.cit.aet.hephaestus.reviews.runs.KeyReaderBesideReviewOperations;
import java.util.function.Function;
import okhttp3.OkHttpClient;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import reactor.netty.http.client.HttpClient;

/**
 * The agent runtime sends the model requests, and the server admits and bills each one before it leaves. The server
 * itself calls a model only through the connection tests in the probe package. {@link RuntimePayments} reads the key to
 * put it into the one answer that permits a call. Any other class that read the provider key of a resolved model could
 * call the model without admission. Connection setup still reads a stored key
 * for its metadata lookups ({@code LlmConnectionProbeService}), which call no model.
 */
class ModelCallBoundaryArchTest extends HephaestusArchitectureTest {
    private static final String PROBE = "de.tum.cit.aet.hephaestus.ai.budgets.probe..";

    /** A call and a method reference both count: either hands the key to the caller. */
    static final ArchRule ONLY_AN_ADMITTED_CALL_READS_A_MODEL_KEY = noClasses()
            .that()
            .resideOutsideOfPackage(PROBE)
            .and()
            .doNotHaveFullyQualifiedName(RuntimePayments.class.getName())
            .should()
            .accessTargetWhere(DescribedPredicate.<JavaAccess<?>>describe(
                    "the provider key of a resolved model",
                    access -> access instanceof JavaCodeUnitAccess<?>
                            && access.getTargetOwner().isEquivalentTo(LlmModelResolver.ProviderCredential.class)
                            && access.getName().equals("apiKey")))
            .because("a connection test and the permission of one call are the only uses of the key");

    /** The permission goes into the response as it is. Only the JSON writer opens its key. */
    static final ArchRule NOBODY_OPENS_THE_KEY_OF_A_PERMISSION = noClasses()
            .should()
            .callMethod(ModelPermission.Key.class, "value")
            .because("the key of a permission goes only into the response to the runtime");

    /** The model egress guard customizes the Spring client builders; an OkHttp client built here would be outside it. */
    static final ArchRule NO_OWN_OKHTTP_CLIENT = noClasses()
            .should()
            .callConstructor(OkHttpClient.class)
            .orShould()
            .callConstructor(OkHttpClient.Builder.class)
            .because("the model egress guard sees only clients built from the application's Spring builders");

    /**
     * Reactor Netty's client sends a request with no Spring builder, so the egress guard never sees it. Server code may
     * configure one as a connector for a WebClient, but not send with it.
     */
    static final ArchRule NO_DIRECT_REACTOR_NETTY_REQUEST = noClasses()
            .should()
            .accessTargetWhere(DescribedPredicate.<JavaAccess<?>>describe(
                    "a request sent with Reactor Netty's client", access -> sendsWithReactorNetty(access)))
            .because("the model egress guard sees only requests sent through the application's Spring clients");

    /**
     * A call whose target returns Reactor Netty's send API, or any method reference to Reactor Netty's client: a
     * reference carries no return type to read, and a connector is configured by call, never by reference.
     */
    private static boolean sendsWithReactorNetty(JavaAccess<?> access) {
        if (access instanceof JavaMethodReference)
            return access.getTargetOwner().isAssignableTo(HttpClient.class);
        return access.getTarget() instanceof AccessTarget.CodeUnitAccessTarget unit
                && (unit.getRawReturnType().isAssignableTo(HttpClient.ResponseReceiver.class)
                        || unit.getRawReturnType().isAssignableTo(HttpClient.WebsocketReceiver.class));
    }

    @Test
    @DisplayName("only a connection test and the permission of a call read a model's provider key")
    void onlyAnAdmittedCallReadsAModelKey() {
        ONLY_AN_ADMITTED_CALL_READS_A_MODEL_KEY.check(classes);
        NOBODY_OPENS_THE_KEY_OF_A_PERMISSION.check(classes);
    }

    @Test
    @DisplayName("server code builds no OkHttp client of its own")
    void noServerCodeBuildsAnOkHttpClient() {
        NO_OWN_OKHTTP_CLIENT.check(classes);
    }

    @Test
    @DisplayName("server code sends no request with Reactor Netty's client directly")
    void noServerCodeSendsWithReactorNettyDirectly() {
        NO_DIRECT_REACTOR_NETTY_REQUEST.check(classes);
    }

    /** Classes that send a model request with a client the egress guard never sees. */
    static final class OwnOkHttpClient {
        OkHttpClient client() {
            return new OkHttpClient.Builder().build();
        }
    }

    static final class OwnReactorNettyRequest {
        Object ask() {
            return HttpClient.create().post().uri("http://model.invalid/v1/chat/completions");
        }
    }

    static final class OwnReactorNettyRequestByReference {
        Function<HttpClient, ?> ask() {
            return HttpClient::post;
        }
    }

    @Test
    @DisplayName("a client outside the egress guard fails its rule")
    void aClientOutsideTheEgressGuardFails() {
        var importer = new ClassFileImporter();

        assertThat(NO_OWN_OKHTTP_CLIENT
                        .evaluate(importer.importClasses(OwnOkHttpClient.class))
                        .hasViolation())
                .isTrue();
        assertThat(NO_DIRECT_REACTOR_NETTY_REQUEST
                        .evaluate(importer.importClasses(OwnReactorNettyRequest.class))
                        .hasViolation())
                .isTrue();
        assertThat(NO_DIRECT_REACTOR_NETTY_REQUEST
                        .evaluate(importer.importClasses(OwnReactorNettyRequestByReference.class))
                        .hasViolation())
                .isTrue();
    }

    /** Classes that call a model with their own client, past the admission. */
    static final class OwnModelClient {
        @Nullable
        String authorization(LlmModelResolver.ProviderCredential credential) {
            return credential.apiKey();
        }
    }

    static final class OwnModelClientByReference {
        Function<LlmModelResolver.ProviderCredential, @Nullable String> authorization() {
            return LlmModelResolver.ProviderCredential::apiKey;
        }
    }

    @Test
    @DisplayName("any other class that reads a provider key fails the rule")
    void anyOtherReaderOfAKeyFails() {
        var importer = new ClassFileImporter();

        assertThat(ONLY_AN_ADMITTED_CALL_READS_A_MODEL_KEY
                        .evaluate(importer.importClasses(OwnModelClient.class))
                        .hasViolation())
                .isTrue();
        assertThat(ONLY_AN_ADMITTED_CALL_READS_A_MODEL_KEY
                        .evaluate(importer.importClasses(OwnModelClientByReference.class))
                        .hasViolation())
                .isTrue();
        assertThat(ONLY_AN_ADMITTED_CALL_READS_A_MODEL_KEY
                        .evaluate(importer.importClasses(KeyReaderBesideThePayments.class))
                        .hasViolation())
                .as("another class in the package of the payments")
                .isTrue();
        assertThat(ONLY_AN_ADMITTED_CALL_READS_A_MODEL_KEY
                        .evaluate(importer.importClasses(KeyReaderBesideReviewOperations.class))
                        .hasViolation())
                .as("a class beside the operations of a review")
                .isTrue();
        assertThat(NOBODY_OPENS_THE_KEY_OF_A_PERMISSION
                        .evaluate(importer.importClasses(KeyReaderBesideThePayments.class))
                        .hasViolation())
                .isTrue();
    }
}
