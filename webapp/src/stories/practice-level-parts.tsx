import type { PracticeStanding, ReviewedPractice } from "@/api/types.gen";
import {
	offersGuide,
	PracticeGuidance,
} from "@/areas/practices/practice-guidance/PracticeGuidance";
import { PracticeGuidanceOnly } from "@/areas/practices/practice-guidance/PracticeGuidanceOnly";
import type { PracticeGuidanceState } from "@/areas/practices/practice-guidance/PracticeIntro";
import { NEVER_APPLIED } from "@/areas/reviews/practice-profile/practice-folds";
import type { PracticeLevelParts } from "@/areas/reviews/practice-profile/PracticeGroupDetailDrawer";
import { PracticeStandingChips } from "@/areas/reviews/practice-profile/PracticeStandingChips";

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
}: PracticeLevelPartsInput): PracticeLevelParts {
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
