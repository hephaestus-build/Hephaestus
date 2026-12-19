package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import jakarta.persistence.Column;
import java.net.http.HttpClient;
import java.util.List;
import java.util.TreeSet;
import java.util.function.LongToIntFunction;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.NativeQuery;

/**
 * The mentor uses existing inbox writers. Only the effect ledger hands work to the outbox.
 * Provider names belong in adapters.
 */
class MentorCoreArchTest extends HephaestusArchitectureTest {
    /** SQL that admits a message: a new event or a new request. A state change of a claimed message is not one. */
    private static final Pattern ADMITS =
            Pattern.compile("(?i)\\binsert\\s+into\\s+(?:public\\.)?mentor_(?:event|request)\\b");

    private static final Pattern PROVIDER = Pattern.compile("(?i).*(?:slack|github|gitlab|outline|figma|apollon).*");

    private static final String MENTOR = BASE_PACKAGE + ".mentor";
    private static final String CONVERSATION = BASE_PACKAGE + ".mentor.conversation";

    /** The ledger of the Mentor's effects. It alone hands an effect to the outbox. */
    private static final String EFFECT_LEDGER = MENTOR + ".runtime.MentorEffects";

    @Test
    void shouldAddNoNewMentorInboxWriter() {
        LegacyBoundaryBaseline.assertMatches(
                "mentor-inbox-writers",
                admitters(classes),
                "Use the existing intake for a mentor event or request and remove the line of a writer you deleted");
    }

    @Test
    void shouldNameNoProviderInTheMentorOrTheConversation() {
        LegacyBoundaryBaseline.assertMatches(
                "mentor-provider-names",
                providerNames(classes, MentorCoreArchTest::inMentorOrConversation),
                "Resolve provider details in the adapter and remove the line of a name you deleted");
    }

    @Test
    void shouldLetAnEffectLeaveOnlyThroughTheEffectLedger() {
        LegacyBoundaryBaseline.assertRuleMatches(
                "mentor-action-dependencies",
                effectsLeaveThroughTheLedger(DescribedPredicate.describe(
                        "mentor classes",
                        type -> (within(type, MENTOR)
                                && !within(type, BASE_PACKAGE + ".mentor.agent")
                                && !within(type, BASE_PACKAGE + ".mentor.conversation")
                                && !within(type, BASE_PACKAGE + ".mentor.integration")
                                && !within(type, BASE_PACKAGE + ".mentor.practices")
                                && !within(type, BASE_PACKAGE + ".mentor.relationship")))),
                classes,
                "Record effects through MentorEffects. Only delivery key construction predates this rule");
    }

    @Test
    void shouldFindAnAdmitterAProviderNameAndAnEffectOutsideTheLedger() {
        JavaClasses fixtures = new ClassFileImporter()
                .importClasses(
                        Inbox.class,
                        Door.class,
                        Deferred.class,
                        Reader.class,
                        SlackPlace.class,
                        Neutral.class,
                        Sender.class);
        assertThat(admitters(fixtures)).containsExactlyInAnyOrder(Door.class.getName(), Deferred.class.getName());
        assertThat(providerNames(fixtures, type -> true))
                .contains(
                        "type " + SlackPlace.class.getName(),
                        "field " + SlackPlace.class.getName() + "#slackTeamId",
                        "column " + Neutral.class.getName() + "#team slack_team_id")
                .noneMatch(entry -> entry.contains("#place"));
        var details = effectsLeaveThroughTheLedger(DescribedPredicate.describe(
                        "fixtures", type -> type.getName().startsWith(MentorCoreArchTest.class.getName() + "$")))
                .evaluate(classesWithTests)
                .getFailureReport()
                .getDetails();
        assertThat(details).anySatisfy(detail -> assertThat(detail).contains("Sender"));
    }

    private static List<String> admitters(JavaClasses types) {
        var admitters = new TreeSet<String>();
        for (JavaClass type : types) {
            for (var call : type.getCodeUnitAccessesFromSelf()) {
                var target = call.getTarget().resolveMember();
                if (target.orElse(null) instanceof JavaMethod method && admits(method)) admitters.add(type.getName());
            }
        }
        return List.copyOf(admitters);
    }

    private static boolean admits(JavaMethod method) {
        return SourceSql.annotationSql(method, false).stream()
                .anyMatch(sql -> ADMITS.matcher(sql).find());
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
        return (within(type, MENTOR)
                        && !within(type, BASE_PACKAGE + ".mentor.agent")
                        && !within(type, BASE_PACKAGE + ".mentor.conversation")
                        && !within(type, BASE_PACKAGE + ".mentor.integration")
                        && !within(type, BASE_PACKAGE + ".mentor.practices")
                        && !within(type, BASE_PACKAGE + ".mentor.relationship"))
                || within(type, CONVERSATION)
                || within(type, BASE_PACKAGE + ".operations.conversation");
    }

    private static boolean within(JavaClass type, String root) {
        return type.getPackageName().equals(root) || type.getPackageName().startsWith(root + ".");
    }

    private static ArchRule effectsLeaveThroughTheLedger(DescribedPredicate<JavaClass> subjects) {
        return noClasses()
                .that(subjects)
                .and(DescribedPredicate.describe(
                        "outside the effect ledger",
                        type -> !topLevel(type).getName().equals(EFFECT_LEDGER)))
                .should()
                .dependOnClassesThat()
                .resideInAPackage(BASE_PACKAGE + ".core.action..")
                .orShould()
                .dependOnClassesThat()
                .haveFullyQualifiedName("org.springframework.web.reactive.function.client.WebClient")
                .orShould()
                .dependOnClassesThat()
                .haveFullyQualifiedName("org.springframework.web.client.RestClient")
                .orShould()
                .dependOnClassesThat()
                .haveFullyQualifiedName("java.net.http.HttpClient")
                .because("an effect is recorded in mentor_effect first, and only its ledger hands it to the outbox");
    }

    private static JavaClass topLevel(JavaClass type) {
        JavaClass top = type;
        while (top.getEnclosingClass().isPresent())
            top = top.getEnclosingClass().get();
        return top;
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    interface Inbox {
        @NativeQuery("INSERT INTO mentor_event (id) VALUES (:id)")
        int insertEvent(long id);

        @NativeQuery("UPDATE mentor_request SET state = 'ENDED' WHERE id = :id")
        int end(long id);
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class Door {
        int admit(Inbox inbox) {
            return inbox.insertEvent(1);
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class Deferred {
        LongToIntFunction later(Inbox inbox) {
            return inbox::insertEvent;
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class Reader {
        int end(Inbox inbox) {
            return inbox.end(1);
        }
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
