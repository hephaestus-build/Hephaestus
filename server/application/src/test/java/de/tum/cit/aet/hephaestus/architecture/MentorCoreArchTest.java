package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import jakarta.persistence.Column;
import java.net.http.HttpClient;
import java.util.List;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Delivery happens outside the mentor core.
 * Provider names belong in adapters.
 */
class MentorCoreArchTest extends HephaestusArchitectureTest {
    private static final Pattern PROVIDER = Pattern.compile("(?i).*(?:slack|github|gitlab|outline|figma).*");

    private static final String MENTOR = BASE_PACKAGE + ".mentoring";
    private static final String CONVERSATION = BASE_PACKAGE + ".mentoring.conversations";

    @Test
    void shouldNameNoProviderInTheMentorOrTheConversation() {
        LegacyBoundaryBaseline.assertMatches(
                "mentor-provider-names",
                providerNames(classes, MentorCoreArchTest::inMentorOrConversation),
                "Resolve provider details in the adapter and remove the line of a name you deleted");
    }

    @Test
    void shouldKeepDeliveryCallsOutsideTheMentorCore() {
        LegacyBoundaryBaseline.assertRuleMatches(
                "mentor-action-dependencies",
                noDirectDelivery(DescribedPredicate.describe("mentor classes", MentorCoreArchTest::inMentor)),
                classes,
                "Use the delivery boundary for provider writes");
    }

    @Test
    void shouldFindAProviderNameAndAnEffectOutsideTheLedger() {
        JavaClasses fixtures = new ClassFileImporter().importClasses(SlackPlace.class, Neutral.class, Sender.class);
        assertThat(providerNames(fixtures, type -> true))
                .contains(
                        "type " + SlackPlace.class.getName(),
                        "field " + SlackPlace.class.getName() + "#slackTeamId",
                        "column " + Neutral.class.getName() + "#team slack_team_id")
                .noneMatch(entry -> entry.contains("#place"));
        var details = noDirectDelivery(DescribedPredicate.describe(
                        "fixtures", type -> type.getName().startsWith(MentorCoreArchTest.class.getName() + "$")))
                .evaluate(classesWithTests)
                .getFailureReport()
                .getDetails();
        assertThat(details).anySatisfy(detail -> assertThat(detail).contains("Sender"));
    }

    /** Types, fields and columns in the Mentor and the conversation that name a provider. */
    private static List<String> providerNames(JavaClasses types, Predicate<JavaClass> scope) {
        var names = new TreeSet<String>();
        for (JavaClass type : types) {
            String owner = type.getName();
            if (!scope.test(type) || type.isAnonymousClass()) continue;
            if (PROVIDER.matcher(type.getSimpleName()).matches()) names.add("type " + owner);
            for (JavaField field : type.getFields()) {
                if (field.getModifiers().contains(JavaModifier.SYNTHETIC)) continue;
                if (PROVIDER.matcher(field.getName()).matches()) {
                    names.add("field " + owner + "#" + field.getName());
                } else if (field.isAnnotatedWith(Column.class)) {
                    String column = field.getAnnotationOfType(Column.class).name();
                    if (PROVIDER.matcher(column).matches())
                        names.add("column " + owner + "#" + field.getName() + " " + column);
                }
            }
        }
        return List.copyOf(names);
    }

    private static boolean inMentorOrConversation(JavaClass type) {
        return inMentor(type) || within(type, CONVERSATION);
    }

    private static boolean inMentor(JavaClass type) {
        return MentoringModules.holds(type.getName())
                && !within(type, CONVERSATION)
                && !within(type, MENTOR + ".relationship");
    }

    private static boolean within(JavaClass type, String root) {
        return type.getPackageName().equals(root) || type.getPackageName().startsWith(root + ".");
    }

    private static ArchRule noDirectDelivery(DescribedPredicate<JavaClass> subjects) {
        return noClasses()
                .that(subjects)
                .should()
                .dependOnClassesThat()
                .resideInAPackage(BASE_PACKAGE + ".context.commands.action..")
                .orShould()
                .dependOnClassesThat()
                .haveFullyQualifiedName("org.springframework.web.reactive.function.client.WebClient")
                .orShould()
                .dependOnClassesThat()
                .haveFullyQualifiedName("org.springframework.web.client.RestClient")
                .orShould()
                .dependOnClassesThat()
                .haveFullyQualifiedName("java.net.http.HttpClient")
                .because("the mentor core uses delivery through its declared interfaces");
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class SlackPlace {
        private String slackTeamId = "";
        private String place = "";
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class Neutral {
        @Column(name = "slack_team_id")
        private String team = "";
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class Sender {
        Object client(HttpClient client) {
            return client;
        }
    }
}
