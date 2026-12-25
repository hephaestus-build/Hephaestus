package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaCodeUnitAccess;
import com.tngtech.archunit.core.domain.JavaFieldAccess;
import com.tngtech.archunit.core.domain.JavaMethod;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.export.AccountExport;
import de.tum.cit.aet.hephaestus.accounts.auth.export.AccountExportRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.export.AccountExportWriter;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonOwned;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.mentor.runtime.AttemptLease;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttemptRepository;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempts;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorIntake;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorPlaceRepository;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorRequest;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorReviewIntakePass;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorReviewSealedIntake;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorSourceRepository;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorTeamAttemptRepository;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorTeamAttempts;
import de.tum.cit.aet.hephaestus.mentor.runtime.Outcome;
import de.tum.cit.aet.hephaestus.mentor.runtime.TeamAttemptLease;
import de.tum.cit.aet.hephaestus.mentor.spi.AttemptBasisWrites;
import de.tum.cit.aet.hephaestus.mentor.spi.IngressEnvelope;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalCommitments;
import de.tum.cit.aet.hephaestus.mentor.spi.Producer;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewHandoff;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import jakarta.persistence.Table;
import jakarta.persistence.criteria.CriteriaDelete;
import jakarta.persistence.criteria.CriteriaUpdate;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.data.repository.Repository;

/**
 * The HTTP command and the durable worker can add export data only through the writer.
 * AccountExportDurabilityIntegrationTest covers the lock order and transaction rollback (#5088).
 */
class AccountOwnedWriteAdmissionArchitectureTest extends HephaestusArchitectureTest {
    private static final Set<JavaCodeUnit> EXPORT_ENTITY_MUTATORS =
            classes.get(AccountExport.class).getFieldAccessesFromSelf().stream()
                    .filter(access -> access.getAccessType() == JavaFieldAccess.AccessType.SET)
                    .filter(access -> access.getTargetOwner().isEquivalentTo(AccountExport.class))
                    .map(JavaFieldAccess::getOrigin)
                    .collect(Collectors.toUnmodifiableSet());
    private static final String EXPORT_TABLE = "account_export";
    private static final String PERSONAL_GOAL_TABLE = "personal_goal";
    private static final Set<String> NON_WRITING_REPOSITORY_METHODS = Set.of(
            "findByIdAndAccountId", "findStatus", "tryLockGeneration", "existsByAccountIdAndStatusIn", "lockSources");

    private static final Pattern EXPORT_DML = Pattern.compile(
            "\\b(?:insert into|update|merge into|delete from|truncate(?: table)?) (?:only )?"
                    + "(?:\"?public\"?\\s*\\.\\s*)?\"?(?:account_export|AccountExport)\"?(?![\\w$])",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern MENTOR_DML = Pattern.compile(
            "\\b(?:insert into|update|merge into|delete from|truncate(?: table)?) (?:only )?"
                    + "(?:\"?public\"?\\s*\\.\\s*)?\"?mentor_"
                    + "(?:attempt|attempt_basis|attempt_basis_edge|effect|event|message|owner|place|request|source"
                    + "|team_owner)"
                    + "\"?(?![\\w$])",
            Pattern.CASE_INSENSITIVE);
    private static final Path PRODUCTION_SOURCES = Path.of("src/main/java");
    private static final String MENTOR_EVENT_REPOSITORY =
            "de.tum.cit.aet.hephaestus.mentor.runtime.MentorEventRepository";
    private static final String MENTOR_REVIEW_REPOSITORY =
            "de.tum.cit.aet.hephaestus.mentor.runtime.MentorReviewRepository";
    private static final String MENTOR_BASIS_REPOSITORY =
            "de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttemptBasisRepository";
    private static final String MENTOR_EFFECT_REPOSITORY =
            "de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffectRepository";
    private static final String MENTOR_WORK_PLACE_REPOSITORY =
            "de.tum.cit.aet.hephaestus.mentor.runtime.MentorWorkPlaceRepository";
    private static final String MENTOR_TEAM_OWNER_REPOSITORY =
            "de.tum.cit.aet.hephaestus.mentor.runtime.MentorTeamOwnerRepository";
    private static final String MENTOR_EFFECTS = "de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffects";
    private static final String MENTOR_EFFECT_PROOFS = "de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffectProofs";
    private static final String MENTOR_BASIS_RECORDER =
            "de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttemptBasisRecorder";
    private static final String ERASURE_REPOSITORY = "de.tum.cit.aet.hephaestus.accounts.auth.AccountErasureRepository";

    @Test
    void shouldEnforceAdmissionForEveryEnrolledAccountOwnedStore() {
        var tables = classes.stream()
                .filter(type -> type.isAnnotatedWith(PersonOwned.class))
                .map(type -> type.getAnnotationOfType(Table.class).name())
                .toList();
        assertThat(tables)
                .as("Enroll each @PersonOwned store in this rule when it enters the person data inventory")
                .containsExactlyInAnyOrder(
                        EXPORT_TABLE,
                        PERSONAL_GOAL_TABLE,
                        "captured_work",
                        "captured_version",
                        "mentor_check_in",
                        "mentoring_plan_person_milestone",
                        "mentor_message",
                        "mentor_place",
                        "mentor_contact_settings",
                        "mentor_attempt",
                        "mentor_attempt_basis",
                        "mentor_attempt_basis_edge",
                        "mentor_effect",
                        "mentor_event",
                        "mentor_owner",
                        "mentor_request",
                        "mentor_source");
        assertThat(classes.stream()
                        .filter(type -> type.isAnnotatedWith(PersonDataStores.class))
                        .flatMap(type -> Arrays.stream(
                                type.getAnnotationOfType(PersonDataStores.class).value())))
                .contains(EXPORT_TABLE)
                .doesNotContain(PERSONAL_GOAL_TABLE);
    }

    /** A capture binds its owner from the principal and locks the account's record before it stores or deletes. */
    @Test
    void shouldAdmitCaptureWritesUnderTheAccountLifecycleFence() {
        String repository = "de.tum.cit.aet.hephaestus.work.submission.capture.CapturedWorkRepository";
        var captures = classes.get("de.tum.cit.aet.hephaestus.work.submission.capture.CapturedWorkService");
        assertThat(classes.stream()
                        .flatMap(type -> type.getMethodCallsFromSelf().stream())
                        .filter(call -> call.getTargetOwner().getName().equals(repository))
                        .filter(call -> call.getName().startsWith("insert")
                                || call.getName().startsWith("delete"))
                        .map(call -> call.getOriginOwner().getName())
                        .distinct())
                .as("Store and delete a capture through CapturedWorkService")
                .containsExactly(captures.getName());
        for (String admission : List.of("holdMember", "delete")) {
            holdsAccountFor(
                    Removals.AccountWrite.RECORD_UPDATE,
                    captures.getMethods().stream()
                            .filter(method -> method.getName().equals(admission)));
            assertThat(captures.getMethods().stream()
                            .filter(method -> method.getName().equals(admission))
                            .flatMap(method -> method.getMethodCallsFromSelf().stream()))
                    .as(admission)
                    .anyMatch(call -> call.getTargetOwner().isEquivalentTo(OwnerScope.class)
                            && call.getName().equals("fromPrincipal"));
        }
        assertThat(captures.getMethods().stream()
                        .filter(method -> method.getName().equals("submit"))
                        .flatMap(method -> method.getMethodCallsFromSelf().stream()))
                .anyMatch(call -> call.getName().equals("holdMember"));
    }

    @Test
    void shouldAdmitPersonalGoalWritesUnderTheAccountLifecycleFence() {
        var repository = classes.get("de.tum.cit.aet.hephaestus.mentor.memory.PersonalGoalRepository");
        assertThat(classes.stream()
                        .filter(type -> type.isAssignableTo(Repository.class))
                        .filter(type -> type.getDirectDependenciesFromSelf().stream()
                                .anyMatch(dependency -> dependency
                                        .getTargetClass()
                                        .getName()
                                        .equals("de.tum.cit.aet.hephaestus.mentor.memory.PersonalGoal"))))
                .containsExactly(repository);

        var goals = classes.get("de.tum.cit.aet.hephaestus.mentor.memory.PersonalGoals");
        var admitWrite = goals.getMethod("admitWrite", PersonAct.class);
        assertThat(admitWrite.getMethodCallsFromSelf())
                .anyMatch(call -> call.getTargetOwner().isEquivalentTo(OwnerScope.class)
                        && call.getName().equals("fromPrincipal"));
        holdsAccountFor(Removals.AccountWrite.RECORD, Stream.of(admitWrite));
        assertThat(goals.getMethod("save", PersonAct.class, long.class, String.class)
                        .getMethodCallsFromSelf())
                .anyMatch(call -> call.getName().equals("admitWrite"));
        assertThat(goals.getMethod("forget", PersonAct.class, long.class).getMethodCallsFromSelf())
                .anyMatch(call -> call.getName().equals("admitWrite"));
    }

    /**
     * A check-in is written only by {@code CheckIns}, after it binds the owner from the principal and holds the
     * account's record write fence, as a personal goal is. A goal Forget, by the
     * owner or by a restore that forgets the goal again, only deletes the check-ins about the goal.
     */
    @Test
    void shouldAdmitCheckInWritesUnderTheAccountLifecycleFence() {
        String repository = "de.tum.cit.aet.hephaestus.mentor.runtime.MentorCheckInRepository";
        var checkIns = classes.get("de.tum.cit.aet.hephaestus.mentor.checkin.CheckIns");
        String goalForget = "de.tum.cit.aet.hephaestus.mentor.memory.PersonalGoals";
        assertThat(classes.stream()
                        .flatMap(type -> type.getMethodCallsFromSelf().stream())
                        .filter(call -> call.getTargetOwner().getName().equals(repository))
                        .filter(call -> !call.getOriginOwner().getName().equals(checkIns.getName()))
                        .filter(call -> !(call.getOriginOwner().getName().equals(goalForget)
                                && call.getName().equals("deleteAboutGoal")))
                        .map(call -> call.getDescription()))
                .as("Write a check-in through CheckIns")
                .isEmpty();
        var admitWrite = checkIns.getMethod("admitWrite", PersonAct.class);
        assertThat(admitWrite.getMethodCallsFromSelf())
                .anyMatch(call -> call.getTargetOwner().isEquivalentTo(OwnerScope.class)
                        && call.getName().equals("fromPrincipal"));
        holdsAccountFor(Removals.AccountWrite.RECORD, Stream.of(admitWrite));
        assertThat(checkIns.getMethods().stream()
                        .filter(method -> method.getName().equals("create")
                                || method.getName().equals("update")))
                .hasSize(2)
                .allSatisfy(method -> assertThat(method.getMethodCallsFromSelf())
                        .anyMatch(call -> call.getName().equals("admitWrite")));
    }

    /** A person's own change to a Mentoring Plan is written only after the owner is bound and the record write fence held. */
    @Test
    void shouldAdmitOwnMilestoneWritesUnderTheAccountLifecycleFence() {
        String repository = "de.tum.cit.aet.hephaestus.mentor.plan.MentoringPlanPersonMilestoneRepository";
        var ownPlans = classes.get("de.tum.cit.aet.hephaestus.mentor.plan.OwnMentoringPlans");
        var writers = classes.stream()
                .flatMap(type -> type.getMethodCallsFromSelf().stream())
                .filter(call -> call.getTargetOwner().getName().equals(repository))
                .filter(call -> !call.getName().startsWith("find"))
                .map(call -> call.getOrigin())
                .distinct()
                .toList();
        assertThat(writers)
                .as("Write an own change through OwnMentoringPlans.setMilestone")
                .singleElement()
                .satisfies(writer -> {
                    assertThat(writer.getOwner()).isEqualTo(ownPlans);
                    assertThat(writer.getName()).isEqualTo("setMilestone");
                    assertThat(writer.getMethodCallsFromSelf())
                            .anyMatch(call -> call.getTargetOwner().isEquivalentTo(OwnerScope.class)
                                    && call.getName().equals("ofJob"))
                            .anyMatch(call -> call.getTargetOwner().isEquivalentTo(PersonDataWriteFence.class)
                                    && call.getName().equals("holdForAccountRecordWrite"));
                });
    }

    /**
     * Each repository has its own writers with the owner bound. {@link MentorIntake} takes provider events and
     * team questions. {@link MentorReviewSealedIntake} records a sealed review's event and {@link MentorReviewIntakePass}
     * opens its request. {@link MentorAttempts} controls personal attempts and their leases. Prepare, renewal and
     * commit share the workspace before the account's write fence. The basis recorder runs inside the fenced read.
     * {@link MentorTeamAttempts} binds the team after taking the workspace. It and team intake write the team's
     * ordering row. {@code MentorWorkPlaceAttempts} binds the work place for its requests, leases and control.
     * {@code MentorEffects} writes effect intents and stores the answer in its place at commit.
     */
    @Test
    void shouldKeepMentorWritesBehindTheFencedIntakes() throws IOException {
        var writers = Set.of(
                Path.of("src/main/java", MentorSourceRepository.class.getName().replace('.', '/') + ".java"),
                Path.of("src/main/java", MentorAttemptRepository.class.getName().replace('.', '/') + ".java"),
                Path.of("src/main/java", MENTOR_EVENT_REPOSITORY.replace('.', '/') + ".java"),
                Path.of("src/main/java", MENTOR_REVIEW_REPOSITORY.replace('.', '/') + ".java"),
                Path.of("src/main/java", MENTOR_BASIS_REPOSITORY.replace('.', '/') + ".java"),
                Path.of(
                        "src/main/java",
                        MentorTeamAttemptRepository.class.getName().replace('.', '/') + ".java"),
                Path.of("src/main/java", MENTOR_EFFECT_REPOSITORY.replace('.', '/') + ".java"),
                Path.of("src/main/java", MentorPlaceRepository.class.getName().replace('.', '/') + ".java"),
                Path.of("src/main/java", MENTOR_WORK_PLACE_REPOSITORY.replace('.', '/') + ".java"),
                Path.of("src/main/java", MENTOR_TEAM_OWNER_REPOSITORY.replace('.', '/') + ".java"));
        try (var files = Files.walk(PRODUCTION_SOURCES)) {
            for (Path file :
                    files.filter(path -> path.toString().endsWith(".java")).toList()) {
                var dml = SourceSql.statements(Files.readString(file)).stream()
                        .filter(sql -> MENTOR_DML.matcher(sql).find())
                        .toList();
                assertThat(writers.contains(file) || dml.isEmpty())
                        .as("Direct mentor DML in %s", file)
                        .isTrue();
            }
        }
        var readsAndErasure = Set.of("owner", "lockSource", "lockRequest", "eraseWorkspace", "eraseSlack");
        assertThat(classes.stream()
                        .flatMap(type -> type.getMethodCallsFromSelf().stream())
                        .filter(call -> call.getTargetOwner().isAssignableTo(MentorSourceRepository.class))
                        .filter(call -> !readsAndErasure.contains(call.getName()))
                        .filter(call -> !call.getOriginOwner().isEquivalentTo(MentorIntake.class))
                        .map(call -> call.getDescription()))
                .as("Write the mentor's provider rows through MentorIntake")
                .isEmpty();
        assertThat(classes.stream()
                        .flatMap(type -> type.getMethodCallsFromSelf().stream())
                        .filter(call -> call.getTargetOwner().isAssignableTo(MENTOR_EVENT_REPOSITORY))
                        .filter(call -> !call.getOriginOwner().isEquivalentTo(MentorReviewSealedIntake.class))
                        .map(call -> call.getDescription()))
                .as("Write a sealed review's event through MentorReviewSealedIntake")
                .isEmpty();
        assertThat(classes.stream()
                        .flatMap(type -> type.getMethodCallsFromSelf().stream())
                        .filter(call -> call.getTargetOwner().isAssignableTo(MENTOR_REVIEW_REPOSITORY))
                        // The sealed-review reads, by account or by team, lock and write nothing.
                        .filter(call -> !call.getName().equals("sealedOf")
                                && !call.getName().equals("sealedOfTeam"))
                        .filter(call -> !call.getOriginOwner().isEquivalentTo(MentorReviewIntakePass.class))
                        .map(call -> call.getDescription()))
                .as("Open a sealed review's request through MentorReviewIntakePass")
                .isEmpty();
        assertThat(classes.stream()
                        .flatMap(type -> type.getMethodCallsFromSelf().stream())
                        .filter(call -> call.getTargetOwner().isAssignableTo(MentorAttemptRepository.class))
                        .filter(call -> !call.getOriginOwner().isEquivalentTo(MentorAttempts.class))
                        // The wire proof reads and share-locks the effect's request; it writes no attempt row.
                        .filter(call -> !(call.getOriginOwner().getName().equals(MENTOR_EFFECT_PROOFS)
                                && Set.of("shareRequest", "requestOf").contains(call.getName())))
                        .map(call -> call.getDescription()))
                .as("Lease the mentor's attempts through MentorAttempts")
                .isEmpty();
        assertThat(classes.stream()
                        .flatMap(type -> type.getMethodCallsFromSelf().stream())
                        .filter(call -> call.getTargetOwner().isAssignableTo(MENTOR_BASIS_REPOSITORY))
                        .filter(call -> !call.getOriginOwner().isAssignableTo(MENTOR_BASIS_RECORDER))
                        .map(call -> call.getDescription()))
                .as("Record what an attempt read through the basis recorder")
                .isEmpty();
        assertThat(classes.stream()
                        .flatMap(type -> type.getMethodCallsFromSelf().stream())
                        .filter(call -> call.getTargetOwner().isAssignableTo(MentorTeamAttemptRepository.class))
                        .filter(call -> !call.getOriginOwner().isEquivalentTo(MentorTeamAttempts.class))
                        .map(call -> call.getDescription()))
                .as("Lease a team's attempts through MentorTeamAttempts")
                .isEmpty();
        assertThat(classes.stream()
                        .flatMap(type -> type.getMethodCallsFromSelf().stream())
                        .filter(call -> call.getTargetOwner().isAssignableTo(MENTOR_WORK_PLACE_REPOSITORY))
                        .filter(call -> !call.getName().equals("sealedOf"))
                        .filter(call -> !call.getOriginOwner()
                                .getName()
                                .equals("de.tum.cit.aet.hephaestus.mentor.runtime.MentorWorkPlaceAttempts"))
                        .map(call -> call.getDescription()))
                .as("Write a work place's requests and attempts through MentorWorkPlaceAttempts")
                .isEmpty();
        assertThat(classes.stream()
                        .flatMap(type -> type.getMethodCallsFromSelf().stream())
                        .filter(call -> call.getTargetOwner().isAssignableTo(MENTOR_TEAM_OWNER_REPOSITORY))
                        .filter(call -> !call.getOriginOwner().isEquivalentTo(MentorTeamAttempts.class)
                                && !call.getOriginOwner().isEquivalentTo(MentorReviewIntakePass.class))
                        .map(call -> call.getDescription()))
                .as("Write and lock a team's ordering row through the team's intake and attempts")
                .isEmpty();
        teamBound(classes.get(MentorReviewIntakePass.class).getMethod("admit", ReviewScope.Team.class, int.class));
        var teamAttempts = classes.get(MentorTeamAttempts.class);
        teamBound(teamAttempts.getMethod("held", ReviewScope.Team.class));
        teamBound(teamAttempts.getMethod("renew", TeamAttemptLease.class, Duration.class));
        for (var method : List.of(
                teamAttempts.getMethod("claim", ReviewScope.Team.class, WorkClass.class, int.class, Duration.class),
                teamAttempts.getMethod("control", ReviewScope.Team.class, MentorRequest.Kind.class, int.class))) {
            assertThat(method.getMethodCallsFromSelf())
                    .as(method.getFullName())
                    .anyMatch(call -> call.getTargetOwner().isEquivalentTo(MentorTeamAttempts.class)
                            && call.getName().equals("held"));
        }
        assertThat(classes.stream()
                        .flatMap(type -> type.getMethodCallsFromSelf().stream())
                        .filter(call -> call.getTargetOwner().isAssignableTo(MENTOR_EFFECT_REPOSITORY))
                        .filter(call -> !call.getOriginOwner().isAssignableTo(MENTOR_EFFECTS))
                        .filter(call -> !call.getOriginOwner().getName().equals(MENTOR_EFFECT_PROOFS))
                        .map(call -> call.getDescription()))
                .as("Write the mentor's effects through MentorEffects, and their outcomes through the effect proof")
                .isEmpty();
        assertThat(classes.stream()
                        .flatMap(type -> type.getMethodCallsFromSelf().stream())
                        .filter(call -> call.getTargetOwner().isAssignableTo(MentorPlaceRepository.class))
                        .filter(call -> !Set.of("findPersonal", "findInWorkspace", "erase")
                                .contains(call.getName()))
                        .filter(call -> !call.getOriginOwner().isAssignableTo(MENTOR_EFFECTS))
                        .map(call -> call.getDescription()))
                .as("Write a person's place and answer with the answer effect through MentorEffects")
                .isEmpty();
        // Intake writes a question's receipt and notice, the commit its terminal effect, a person's erasure
        // retracts, and the settlement of a notice that ended undelivered its re-arm.
        assertThat(classes.stream()
                        .flatMap(type -> type.getMethodCallsFromSelf().stream())
                        .filter(call -> call.getTargetOwner().isAssignableTo(MENTOR_EFFECTS))
                        .filter(call -> !call.getOriginOwner().isAssignableTo(MENTOR_EFFECTS))
                        .filter(call -> !call.getOriginOwner().isEquivalentTo(MentorIntake.class)
                                && !call.getOriginOwner()
                                        .getName()
                                        .equals("de.tum.cit.aet.hephaestus.mentor.runtime.MessageKindRules")
                                && !call.getOriginOwner()
                                        .getName()
                                        .equals("de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffectErasure")
                                && !call.getOriginOwner().getName().equals(MENTOR_EFFECT_PROOFS))
                        .map(call -> call.getDescription()))
                .as("Write effect intents only in intake, the commit, a person's erasure and a notice's re-arm")
                .isEmpty();
        // A team's prepare, commit and read take every current member's write fence after the team's binding.
        var enter = teamAttempts.getMethod("enter", ReviewScope.Team.class);
        teamBound(enter);
        holdsAccountFor(Removals.AccountWrite.CONTENT, Stream.of(enter));
        for (var method : List.of(
                teamAttempts.getMethod("prepare", TeamAttemptLease.class),
                teamAttempts.getMethod("commit", TeamAttemptLease.class, Outcome.class),
                // The read hold's body, which holdForRead and currentReview share.
                teamAttempts.getMethod("hold", TeamAttemptLease.class, Collection.class))) {
            assertThat(method.getMethodCallsFromSelf())
                    .as(method.getFullName())
                    .anyMatch(call -> call.getTargetOwner().isEquivalentTo(MentorTeamAttempts.class)
                            && call.getName().equals("enter"));
        }
        var attempts = classes.get(MentorAttempts.class);
        fenced(attempts.getMethod("prepare", AttemptLease.class));
        // Both commits, the one that ends the attempt and the one that keeps a review's work, share this body.
        fenced(attempts.getMethod("write", AttemptLease.class, Outcome.class, boolean.class));
        // Both claims share this body.
        fenced(attempts.getMethod(
                "claimOf", long.class, MentorRequest.Kind.class, WorkClass.class, int.class, Duration.class));
        fenced(attempts.getMethod("renew", AttemptLease.class, Duration.class));
        fenced(attempts.getMethod("returnClaim", AttemptLease.class));
        fenced(attempts.getMethod("control", long.class, MentorRequest.Kind.class, int.class));
        fenced(classes.get(MentorReviewIntakePass.class).getMethod("admit", long.class, int.class));
        fenced(classes.get(MentorIntake.class).getMethod("admit", IngressEnvelope.class, Producer.class));
        fenced(classes.get(MentorReviewSealedIntake.class).getMethod("admit", SealedReviewHandoff.SealedReview.class));
    }

    /**
     * What a personal attempt read is recorded only by the personal commitments reader, which the attempt's prepare
     * calls after it locked the caller's own lease. A second caller would record on whatever lease the attempt names.
     */
    @Test
    void shouldRecordWhatAnAttemptReadOnlyFromThePersonalCommitmentsReader() {
        assertThat(classes.stream()
                        .flatMap(type -> type.getCodeUnitAccessesFromSelf().stream())
                        .filter(call -> call.getTargetOwner().isAssignableTo(AttemptBasisWrites.class)
                                && call.getName().equals("record"))
                        .filter(call -> !call.getOriginOwner().isAssignableTo(PersonalCommitments.class)
                                || !call.getOrigin().getName().equals("forTurn"))
                        .map(call -> call.getDescription()))
                .as("Record an attempt's basis only from PersonalCommitments.forTurn, inside the attempt's prepare")
                .isEmpty();
    }

    /** A team's transaction holds its workspace before it binds the team, and it never binds an account. */
    private static void teamBound(JavaMethod method) {
        assertThat(method.getMethodCallsFromSelf())
                .as(method.getFullName())
                .anyMatch(call -> call.getTargetOwner().isAssignableTo(WorkspaceLocks.class)
                        && call.getName().matches("holdActive|tryHold"))
                .anyMatch(call -> call.getTargetOwner().isAssignableTo(OwnerScope.class)
                        && call.getName().equals("ofTeamJob"))
                .noneMatch(call -> call.getTargetOwner().isAssignableTo(OwnerScope.class)
                        && call.getName().equals("ofJob"));
    }

    /** The methods hold the account, and {@code kind} is the only kind of write that they name. */
    private static void holdsAccountFor(Removals.AccountWrite kind, Stream<JavaMethod> methods) {
        assertThat(methods.filter(method -> method.getMethodCallsFromSelf().stream()
                        .anyMatch(call -> call.getTargetOwner().isAssignableTo(Removals.class)
                                && call.getName().equals("holdForAccount"))))
                .isNotEmpty()
                .allSatisfy(method -> assertThat(method.getFieldAccesses().stream()
                                .filter(access -> access.getTargetOwner().isEquivalentTo(Removals.AccountWrite.class))
                                .map(JavaFieldAccess::getName)
                                .distinct())
                        .as(method.getFullName())
                        .containsExactly(kind.name()));
    }

    private static void fenced(JavaMethod admit) {
        holdsAccountFor(Removals.AccountWrite.CONTENT, Stream.of(admit));
        assertThat(admit.getMethodCallsFromSelf())
                .as(admit.getFullName())
                .anyMatch(call -> call.getTargetOwner().isAssignableTo(OwnerScope.class)
                        && call.getName().equals("ofJob"));
    }

    @Test
    void shouldKeepExportWritesBehindLifecycleAdmission() {
        assertThat(classes.stream()
                        .filter(type -> type.isAssignableTo(Repository.class))
                        .filter(AccountOwnedWriteAdmissionArchitectureTest::referencesExport))
                .as("Use the guarded export writer instead of adding another export repository")
                .containsExactly(classes.get(AccountExportRepository.class));

        assertThat(unadmittedExportAccesses(classes.stream()))
                .as("Use AccountExportWriter for persistent export writes")
                .isEmpty();

        JavaClass writer = classes.get(AccountExportWriter.class);
        assertThat(writer.getMethod("createPending", long.class).getMethodCallsFromSelf())
                .anyMatch(call ->
                        call.getTargetOwner().equals(writer) && call.getName().equals("admit"));
        assertThat(writer.getMethod("finish", Long.class, Long.class, Supplier.class, String.class)
                        .getMethodCallsFromSelf())
                .anyMatch(call ->
                        call.getTargetOwner().equals(writer) && call.getName().equals("admit"));
        assertThat(writer.getMethod("admit", long.class).getMethodCallsFromSelf())
                .anyMatch(call -> call.getTargetOwner().isEquivalentTo(AccountRepository.class)
                        && call.getName().equals("lockStatusForShare"));
    }

    private static boolean referencesExport(JavaClass type) {
        return type.getDirectDependenciesFromSelf().stream()
                .anyMatch(dependency -> dependency.getTargetClass().isEquivalentTo(AccountExport.class));
    }

    private static Stream<String> unadmittedExportAccesses(Stream<JavaClass> types) {
        return types.flatMap(type -> type.getCodeUnitAccessesFromSelf().stream())
                .filter(access -> !allowedExportAccess(access))
                .map(JavaCodeUnitAccess::getDescription);
    }

    private static boolean allowedExportAccess(JavaCodeUnitAccess<?> access) {
        boolean repository = access.getTargetOwner().isAssignableTo(AccountExportRepository.class);
        boolean entity = access.getTargetOwner().isAssignableTo(AccountExport.class);
        var target = access.getTarget();
        // A class that names the export entity may build or execute a bulk mutation only at admission.
        boolean criteria = (isBulkCriteria(access.getTargetOwner())
                        || isBulkCriteria(target.getRawReturnType())
                        || target.getRawParameterTypes().stream()
                                .anyMatch(AccountOwnedWriteAdmissionArchitectureTest::isBulkCriteria))
                && referencesExport(access.getOriginOwner());
        if (!repository && !entity && !criteria) {
            return true;
        }
        var writer = classes.get(AccountExportWriter.class);
        var origin = access.getOrigin();
        boolean create = origin.equals(writer.getMethod("createPending", long.class));
        boolean finish =
                origin.equals(writer.getMethod("finish", Long.class, Long.class, Supplier.class, String.class));
        boolean fail = origin.equals(writer.getMethod("fail", AccountExport.class, String.class));
        String operation = access.getName();

        if (criteria) {
            return create || finish;
        }
        if (repository) {
            return switch (operation) {
                case "saveAndFlush" -> create;
                case "lockByIdAndAccountId" -> finish;
                case "save" -> finish || fail;
                // Retention only expires existing rows and clears their payloads.
                case "expireReadyBefore" -> true;
                default -> NON_WRITING_REPOSITORY_METHODS.contains(operation);
            };
        }
        return switch (operation) {
            case "<init>" -> create;
            case "markFailed" -> fail; // Clears data from the locked row.
            // JPA can flush a changed managed entity, even without a repository save.
            default ->
                finish || access.getTarget().resolveMember().stream().noneMatch(EXPORT_ENTITY_MUTATORS::contains);
        };
    }

    private static boolean isBulkCriteria(JavaClass type) {
        return type.isAssignableTo(CriteriaUpdate.class) || type.isAssignableTo(CriteriaDelete.class);
    }

    @Test
    void shouldRejectExportCriteriaMutations() {
        var fixture = classesWithTests.get(AccountOwnedWriteAdmissionFixtures.CriteriaWrites.class);
        assertThat(unadmittedExportAccesses(Stream.of(fixture)))
                .anySatisfy(detail -> assertThat(detail).contains("rewritePayload", "createCriteriaUpdate"))
                .anySatisfy(detail -> assertThat(detail).contains("rewritePayload", "createQuery"))
                .anySatisfy(detail -> assertThat(detail).contains("deleteExports", "createCriteriaDelete"))
                .anySatisfy(detail -> assertThat(detail).contains("deleteExports", "createQuery"))
                .noneSatisfy(detail -> assertThat(detail).contains("readExports"));
    }

    @Test
    void shouldReserveDirectExportDmlForErasure() throws IOException {
        var erasure = classes.get(ERASURE_REPOSITORY).getMethod("deleteExports", Long.class);
        assertThat(exportDml(SourceSql.annotationSql(erasure, false)))
                .as("Account erasure may delete exports after locking their account")
                .containsExactly(
                        "WITH locked AS MATERIALIZED ( SELECT id FROM account_export WHERE account_id = :accountId"
                                + " ORDER BY id FOR UPDATE ) DELETE FROM account_export WHERE id IN (SELECT id FROM locked)");
        assertThat(exportQueryViolations(classes.stream()
                        .flatMap(type -> type.getMethods().stream())
                        .filter(method -> !method.equals(erasure))))
                .as("Use AccountExportWriter for modifying queries on exports")
                .isEmpty();

        try (var files = Files.walk(PRODUCTION_SOURCES)) {
            for (Path file :
                    files.filter(path -> path.toString().endsWith(".java")).toList()) {
                var inSource = SourceSql.statements(SourceSql.withoutQueryAnnotations(Files.readString(file)));
                assertThat(exportDml(inSource))
                        .as("Direct export DML in %s", file)
                        .isEmpty();
            }
        }
    }

    @Test
    void shouldRejectCompiledExportQueriesAssembledFromConstants() throws IOException {
        var fixture = classesWithTests.get(AccountOwnedWriteAdmissionFixtures.ConstantQueries.class);
        var source = Path.of("src/test/java")
                .resolve(AccountOwnedWriteAdmissionFixtures.class.getName().replace('.', '/') + ".java");
        assertThat(exportDml(SourceSql.statements(Files.readString(source))))
                .as("The old source-only scan misses all three statements")
                .isEmpty();
        String method = fixture.getName() + ".";
        assertThat(exportQueryViolations(fixture.getMethods().stream()))
                .containsExactlyInAnyOrder(
                        method + "nativeUpdate() runs UPDATE account_export SET payload = NULL",
                        method + "nativeDelete() runs DELETE FROM account_export",
                        method + "jpqlUpdate(java.lang.String) runs UPDATE AccountExport e SET e.status = :status");
    }

    private static Stream<String> exportQueryViolations(Stream<JavaMethod> methods) {
        return methods.flatMap(method -> exportDml(SourceSql.annotationSql(method, false)).stream()
                .map(sql -> method.getFullName() + " runs " + sql));
    }

    private static List<String> exportDml(List<String> statements) {
        return statements.stream().filter(sql -> EXPORT_DML.matcher(sql).find()).toList();
    }
}
