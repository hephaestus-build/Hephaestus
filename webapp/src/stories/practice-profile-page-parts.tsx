import type { GroupRef, PracticeStanding, ProfileReviewRef } from "@/api/types.gen";
import {
	PRACTICE_PROFILE_INTRO,
	PRACTICE_PROFILE_TITLE,
	PracticeProfilePageHeader,
} from "@/areas/mentoring/conversations/feedback/PracticeProfilePageHeader";
import {
	AiChoiceStopsReviews,
	firstRunApplies,
	ProfileFirstRun,
} from "@/areas/mentoring/conversations/feedback/ProfileFirstRun";
import { PracticeStandingSummary } from "@/areas/reviews/checks/summary/PracticeStandingSummary";
import { countPracticeStandings } from "@/areas/reviews/vocabulary/standing-counts";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import type { FirstReviewInput } from "@/integrations/items/first-review";

interface PracticeProfilePagePartsInput {
	latestReview?: ProfileReviewRef;
	practices: PracticeStanding[];
	groups: GroupRef[];
	loading?: boolean;
	firstRun?: Omit<FirstReviewInput, "reviewed">;
}

/** The practice profile page's header and notes, as its route draws them. */
export function practiceProfilePageParts({
	latestReview,
	practices,
	groups,
	loading = false,
	firstRun,
}: PracticeProfilePagePartsInput) {
	const reviewed = latestReview !== undefined;
	return {
		header: (
			<PracticeProfilePageHeader
				latestReview={latestReview}
				attempt={firstRun?.activeReview ?? firstRun?.finishedWithoutChecks}
				standing={
					<PracticeStandingSummary
						counts={countPracticeStandings(practices)}
						practiceCount={practices.length}
						groupCount={groups.length}
						loading={loading}
					/>
				}
				loading={loading}
			/>
		),
		failedHeader: (
			<PageHeader title={PRACTICE_PROFILE_TITLE} description={PRACTICE_PROFILE_INTRO} />
		),
		firstRun:
			firstRun !== undefined &&
			firstRunApplies(firstRun.readiness, reviewed, firstRun.activeReview) ? (
				<ProfileFirstRun {...firstRun} reviewed={reviewed} />
			) : undefined,
		aiChoiceNotice: firstRun && <AiChoiceStopsReviews {...firstRun} reviewed={reviewed} />,
	};
}
