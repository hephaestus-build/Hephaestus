import { Link, lazyRouteComponent } from "@tanstack/react-router";

import type { LearningOutcome } from "@/api/types.gen";
import { parseDetailStack } from "@/components/patterns/details/drawer/detail-stack";
import { DetailDrawerStack } from "@/components/patterns/details/drawer/DetailDrawerStack";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { levelPathAt } from "@/components/patterns/details/drawer/level-path";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import type { FeedbackTab } from "@/domain/feedback/feedback-card-model";
import type { OpenRow } from "@/domain/learning/CompetencyList";
import type { EntryRef } from "@/domain/learning/learning-entry";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { combinePanelStates } from "@/lib/panel-state";
import { useLearningOutcomes } from "@/modules/learning/outcomes/use-learning-outcomes";
import { InFocusContainer } from "@/modules/plans/goals/InFocusContainer";
import { developmentAreas, thingsToTry } from "@/modules/profile/insights/development-areas";
import { ProfilePage } from "@/modules/profile/insights/ProfilePage";
import { useReviewQuestions } from "@/modules/reviews/checks/use-review-questions";
import { useAuth } from "@/runtime/auth/AuthContext";

import {
	learningLevel,
	OTHER_QUESTIONS_LEVEL,
	PROFILE_LEVEL_KINDS,
} from "@/modules/mentoring/sessions/profile-address";
import { useOwnFeedback } from "./-use-own-feedback";

const ProfileLevel = lazyRouteComponent(async () => import("./-ProfileLevel"), "ProfileLevel");

/** The status of a question reads the same time, so the answers behind it are all in the list. */
const DAYS = 90;

const entryLink = (key: string) => <DetailStackLink entry={learningLevel(key)} />;

export interface ProfileProps {
	workspaceSlug: string;
	tab: FeedbackTab;
	detail: string[] | undefined;
}

/**
 * What Mentoring, Plans, Learning and Reviews know about the reader, on one page. Each read fails in
 * its own section. Reviews and Learning load and fail as one, because a question without its
 * competency would stand under "Other questions".
 */
export function Profile({ workspaceSlug, tab, detail }: ProfileProps) {
	const { getUserId } = useAuth();
	const stack = parseDetailStack(detail, PROFILE_LEVEL_KINDS);
	const controls = useDetailStack();

	const feedback = useOwnFeedback({
		workspaceSlug,
		returnTo: `/w/${workspaceSlug}/profile`,
		tab,
		onTabChange: (next) => controls.setView({ feedback: next }),
		onOpenPractice: (key) => controls.open(learningLevel(key)),
	});
	const learning = useLearningOutcomes(workspaceSlug);
	const reviews = useReviewQuestions({ workspaceSlug, work: "MINE", days: DAYS });

	const outcomes = learning.status === "ready" ? learning.outcomes : [];
	const reviewed = reviews.status === "ready" ? reviews.reviewed : undefined;
	const areas = developmentAreas(outcomes, reviewed?.questions ?? []);
	const state = combinePanelStates([learning, reviews]);
	const reader = { workspace: workspaceSlug, account: getUserId() ?? "" };
	const pathAt = levelPathAt(stack, {
		pageLabel: PAGE_LABELS.profile,
		labelOf: ({ kind, id }) =>
			kind === "questions"
				? "Other questions"
				: (outcomes.find(({ key }) => key === id)?.name ?? "Learning"),
	});

	return (
		<>
			<ProfilePage
				reader={reader}
				{...feedback}
				focus={(questions) => (
					<InFocusContainer
						workspaceSlug={workspaceSlug}
						learning={learning}
						questions={questions}
						entryLink={entryLink}
						goalsLink={<Link to="/our-work" search={{ chromeWorkspace: workspaceSlug }} />}
						tryNext={nextToTry(outcomes)}
					/>
				)}
				areas={{
					competencies: areas.competencies,
					other:
						areas.other.length > 0 || (reviewed?.otherFindings ?? 0) > 0
							? {
									questions: areas.other,
									link: <DetailStackLink entry={OTHER_QUESTIONS_LEVEL} />,
								}
							: undefined,
					entryLink,
					open: openRow(stack[0], areas.competencies),
					state,
				}}
			/>
			<DetailDrawerStack stack={stack} onClose={controls.close}>
				{(entry, level) => (
					<ProfileLevel
						workspaceSlug={workspaceSlug}
						entry={entry}
						nested={level.nested}
						path={pathAt(level)}
						reader={reader}
						days={DAYS}
						learning={outcomes}
						reviewed={reviewed}
						areas={areas}
						entryLink={entryLink}
						state={state}
					/>
				)}
			</DetailDrawerStack>
		</>
	);
}

/** The first thing to try for each outcome that has one. */
function nextToTry(outcomes: readonly LearningOutcome[]): ReadonlyMap<string, EntryRef> {
	return new Map(
		outcomes.flatMap((outcome) =>
			thingsToTry(outcome, outcomes)
				.slice(0, 1)
				.map((next) => [outcome.key, next] as const),
		),
	);
}

/** The row that stays marked under an open level. An outcome of two competencies marks the first. */
function openRow(
	open:
		| ReturnType<typeof parseDetailStack<(typeof PROFILE_LEVEL_KINDS)[number]>>[number]
		| undefined,
	competencies: ReturnType<typeof developmentAreas>["competencies"],
): OpenRow | undefined {
	if (open === undefined) {
		return undefined;
	}
	if (open.kind === "questions") {
		return "other";
	}
	if (competencies.some(({ key }) => key === open.id)) {
		return { competency: open.id };
	}
	const parent = competencies.find(({ outcomes }) => outcomes.some(({ key }) => key === open.id));
	return parent && { competency: parent.key, outcome: open.id };
}
