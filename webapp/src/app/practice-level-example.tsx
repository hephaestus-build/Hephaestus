import type { Practice, PracticeStanding, CheckDetail, ReviewedPractice } from "@/api/types.gen";
import { WorkspacePracticeDefinitionPreview } from "@/areas/learning/catalog/adoption/admin/WorkspacePracticeDefinitionPreview";
import { offersGuide, PracticeGuidance } from "@/areas/learning/material/guidance/PracticeGuidance";
import { PracticeGuidanceOnly } from "@/areas/learning/material/guidance/PracticeGuidanceOnly";
import type { PracticeGuidanceState } from "@/areas/learning/material/guidance/PracticeIntro";
import type { PracticeLevelParts } from "@/areas/mentoring/conversations/feedback/PracticeGroupDetailDrawer";
import { ReviewCheckDetails } from "@/areas/reviews/checks/history/ReviewCheckRow";
import { changedCheckFilter } from "@/areas/reviews/checks/summary/check-filter";
import { NEVER_APPLIED } from "@/areas/reviews/checks/summary/practice-folds";
import {
	practiceChecksTab,
	practiceTimeframe,
} from "@/areas/reviews/checks/summary/practice-level-slots";
import type { PracticeChecksProps } from "@/areas/reviews/checks/summary/PracticeChecks";
import { PracticeStandingChips } from "@/areas/reviews/checks/summary/PracticeStandingChips";
import { StandingSummaryBox } from "@/areas/reviews/vocabulary/StandingSummaryBox";
import { currentDefinition } from "@/domain/learning/practice-definition";
import { mockPracticeDefinitionOptions } from "@/mocks/fixtures/practice";

import { checkFeedbackRows } from "@/app/own-feedback-example";
import { STORY_NOW } from "@/stories/story-clock";

/** What the practice profile route reads to draw the practice level's standing and guidance. */
export interface PracticeLevelPartsInput {
	practice?: PracticeStanding;
	/** The name and words of a practice with no standing, from the workspace's catalog. */
	described?: Pick<ReviewedPractice, "name" | "whyItMatters" | "whatGoodLooksLike">;
	guidance: PracticeGuidanceState;
	/** Every check that counts says that the practice did not apply. */
	neverApplied?: boolean;
}

const NO_WORDS = { whyItMatters: null, whatGoodLooksLike: null };

/** The practice level's standing and guidance, as the practice profile route draws them. */
export function practiceLevelParts({
	practice,
	described,
	guidance,
	neverApplied = false,
}: PracticeLevelPartsInput): Omit<PracticeLevelParts, "checks" | "timeframe"> {
	const words = practice ?? described ?? NO_WORDS;
	const note = neverApplied ? NEVER_APPLIED.description : undefined;
	return {
		chips: practice && <PracticeStandingChips practice={practice} />,
		guide: offersGuide(words, guidance, neverApplied) ? (
			<PracticeGuidance words={words} guidance={guidance} note={note} />
		) : undefined,
		guidanceOnly: <PracticeGuidanceOnly words={words} guidance={guidance} />,
	};
}

/**
 * The practice level's Checks tab and its timeframe, as the practice profile route draws them
 * from the review history. Without `onFilterChange` the level offers no timeframe, and the history
 * no filter bar.
 */
export function practiceCheckParts(
	props: PracticeChecksProps,
): Pick<PracticeLevelParts, "checks" | "timeframe"> {
	const { filter, onFilterChange } = props;
	return {
		checks: practiceChecksTab(props),
		timeframe:
			onFilterChange &&
			practiceTimeframe(STORY_NOW, filter.since, (since) =>
				onFilterChange(changedCheckFilter(filter, { since })),
			),
	};
}

/** The Checks tab of a practice with no reviews yet, for stories that do not open it. */
export const NO_PRACTICE_CHECKS = practiceCheckParts({
	feed: {
		status: "ready",
		reviews: [],
		hasMore: false,
		isLoadingMore: false,
		onLoadMore: () => undefined,
	},
	filter: {},
	skeletonRows: 3,
});

/**
 * What the route reads to draw the practice level's Checks tab, under the names the level's
 * stories give it.
 */
export interface PracticeChecksInput {
	feed: PracticeChecksProps["feed"];
	checkFilter?: PracticeChecksProps["filter"];
	onCheckFilterChange?: PracticeChecksProps["onFilterChange"];
	selectedCheck?: PracticeChecksProps["selected"];
	renderCheck?: PracticeChecksProps["renderCheck"];
	skeletonRows: number;
}

/** A check open in the history, as the route draws its detail once read. */
export function checkDetail(check: CheckDetail) {
	return <ReviewCheckDetails check={check} renderFeedback={checkFeedbackRows()} />;
}

/** The definition under the review sheet's level-three heading. */
export function reviewPracticeDefinition(practice: Practice) {
	return (
		<WorkspacePracticeDefinitionPreview
			slug={practice.slug}
			kind={practice.kind}
			definition={currentDefinition(practice)}
			version={practice.currentVersion.number}
			options={mockPracticeDefinitionOptions}
			headingLevel={4}
		/>
	);
}

/** A group with a mix of strengths, feedback and practices without a review. */
export const groupStandingSummary = (
	<StandingSummaryBox
		label="5 practices in this group"
		counts={{ STRENGTH: 3, DEVELOPING: 1, NOT_OBSERVED: 1 }}
	/>
);
