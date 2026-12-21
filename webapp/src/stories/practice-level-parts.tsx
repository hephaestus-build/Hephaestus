import type { PracticeStanding, ResultDetail, ReviewedPractice } from "@/api/types.gen";
import {
	offersGuide,
	PracticeGuidance,
} from "@/areas/practices/practice-guidance/PracticeGuidance";
import { PracticeGuidanceOnly } from "@/areas/practices/practice-guidance/PracticeGuidanceOnly";
import type { PracticeGuidanceState } from "@/areas/practices/practice-guidance/PracticeIntro";
import { changedObservationFilter } from "@/areas/reviews/practice-profile/observation-filter";
import { NEVER_APPLIED } from "@/areas/reviews/practice-profile/practice-folds";
import {
	practiceObservationsTab,
	practiceTimeframe,
} from "@/areas/reviews/practice-profile/practice-level-slots";
import type { PracticeLevelParts } from "@/areas/reviews/practice-profile/PracticeGroupDetailDrawer";
import type { PracticeObservationsProps } from "@/areas/reviews/practice-profile/PracticeObservations";
import { PracticeStandingChips } from "@/areas/reviews/practice-profile/PracticeStandingChips";
import { ReviewResultDetails } from "@/areas/reviews/profile/ReviewResultRow";

import { observationFeedbackRows } from "./feedback-rows";
import { STORY_NOW } from "./story-clock";

/** What the practice profile route reads to draw the practice level's standing and guidance. */
export interface PracticeLevelPartsInput {
	practice?: PracticeStanding;
	/** The name and words of a practice with no standing, from the workspace's catalog. */
	described?: Pick<ReviewedPractice, "name" | "whyItMatters" | "whatGoodLooksLike">;
	guidance: PracticeGuidanceState;
	/** Every observation that counts says that the practice did not apply. */
	neverApplied?: boolean;
}

const NO_WORDS = { whyItMatters: null, whatGoodLooksLike: null };

/** The practice level's standing and guidance, as the practice profile route draws them. */
export function practiceLevelParts({
	practice,
	described,
	guidance,
	neverApplied = false,
}: PracticeLevelPartsInput): Omit<PracticeLevelParts, "observations" | "timeframe"> {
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
 * The practice level's Observations tab and its timeframe, as the practice profile route draws them
 * from the review history. Without `onFilterChange` the level offers no timeframe, and the history
 * no filter bar.
 */
export function practiceObservationParts(
	props: PracticeObservationsProps,
): Pick<PracticeLevelParts, "observations" | "timeframe"> {
	const { filter, onFilterChange } = props;
	return {
		observations: practiceObservationsTab(props),
		timeframe:
			onFilterChange &&
			practiceTimeframe(STORY_NOW, filter.since, (since) =>
				onFilterChange(changedObservationFilter(filter, { since })),
			),
	};
}

/** The Observations tab of a practice with no reviews yet, for stories that do not open it. */
export const NO_PRACTICE_OBSERVATIONS = practiceObservationParts({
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
 * What the route reads to draw the practice level's Observations tab, under the names the level's
 * stories give it.
 */
export interface PracticeObservationsInput {
	feed: PracticeObservationsProps["feed"];
	observationFilter?: PracticeObservationsProps["filter"];
	onObservationFilterChange?: PracticeObservationsProps["onFilterChange"];
	selectedObservation?: PracticeObservationsProps["selected"];
	renderObservation?: PracticeObservationsProps["renderObservation"];
	skeletonRows: number;
}

/** An observation open in the history, as the route draws its detail once read. */
export function observationDetail(result: ResultDetail) {
	return <ReviewResultDetails result={result} renderFeedback={observationFeedbackRows()} />;
}
