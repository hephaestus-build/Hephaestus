import type { PracticeStanding } from "@/api/types.gen";
import { isSettledStanding } from "@/areas/reviews/vocabulary/practice-group-standing-defs";
import { StandingBadge, TrendNote } from "@/areas/reviews/vocabulary/StandingBadge";
import { StandingBasisNote } from "@/areas/reviews/vocabulary/StandingBasisNote";

import { NoStandingYetBadge } from "./FoldedPractices";
import { practiceNoStandingYetReason } from "./practice-folds";

export interface PracticeStandingChipsProps {
	practice: PracticeStanding;
}

/**
 * Where the reader stands on the practice, under the practice level's title. A practice with no
 * standing yet, whether it never applied, nobody reviewed it or there was nothing to report, reads as
 * its folded row does: one "No standing yet", with why behind it and no trend.
 */
export function PracticeStandingChips({ practice }: PracticeStandingChipsProps) {
	if (!isSettledStanding(practice.standing)) {
		// With no standing there is nothing to compare, and the trend chip says so with its sentence.
		return (
			<span className="inline-flex flex-wrap items-center gap-x-5 gap-y-2">
				<NoStandingYetBadge reason={practiceNoStandingYetReason(practice)} />
				<TrendNote scope="practice" />
			</span>
		);
	}
	return (
		<>
			{/* A little more room between the standing and its trend, so they read as two facts. */}
			<span className="inline-flex flex-wrap items-center gap-x-5 gap-y-2">
				<StandingBadge
					standing={practice.standing}
					scope="practice"
					support={practice.trendSupport ?? undefined}
				/>
				<TrendNote
					direction={practice.direction ?? undefined}
					support={practice.trendSupport ?? undefined}
					scope="practice"
				/>
			</span>
			<StandingBasisNote basis={practice.basis} />
		</>
	);
}
