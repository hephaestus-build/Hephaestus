import type { ReactNode } from "react";
import type { OwnFeedbackRef, ResultList } from "@/api/types.gen";
import { ItemScope } from "@/integrations/items/ItemReference";

import { Timeline } from "@/components/ui/timeline";

import { ReviewCard } from "./ReviewCard";
import type { ReviewEntry } from "./reviews";
import { TimelineItemSkeleton } from "./TimelineItem";

export interface ReviewTimelineProps {
	/** Only the signed-in reader's own results may offer native context. */
	ownEvidence?: boolean;
	reviews: ReviewEntry[];
	/** The reader's feedback under each review's observations; see `ReviewCard`. */
	renderFeedback?: (feedback: OwnFeedbackRef[]) => ReactNode;
	/** Route-owned, lazy detail for one observation. */
	renderObservation?: (result: ResultList) => ReactNode;
	/** Off on a practice's own level, where every row is that practice and no row repeats it. */
	showPracticeName?: boolean;
	/**
	 * Whether a result arrives open; without it every one does, a feed the reader skims for what it
	 * found. A practice's own level opens one row by its rule (`practice-profile/observation-filter.ts`).
	 */
	openOnArrival?: (result: ResultList) => boolean;
	/** The observation a link asked for, which its row marks as selected. */
	selectedResultId?: string;
	/** True while the search narrows the history: every observation shown matched it and wears the bar. */
	marksSearchMatches?: boolean;
	/** True while earlier reviews exist below the fold: the rail then ends in a dashed tail. */
	continues?: boolean;
	/** Placeholder cards after the last review while the next page loads; the list is then busy. */
	loadingMore?: number;
}

/**
 * The reviews are a `list` of events, not UI SDK's `feed`. A feed counts only the reviews that are
 * loaded, so a screen reader would hear "5 of 5" while earlier reviews still exist. Revisit when the
 * SDK takes an unknown size. The list does not loop: Down on the last loaded review stays there, so
 * the reader does not jump back to the newest review while more load below.
 */
export function ReviewTimeline({
	reviews,
	ownEvidence,
	renderFeedback,
	renderObservation,
	showPracticeName = true,
	openOnArrival,
	selectedResultId,
	marksSearchMatches = false,
	continues = false,
	loadingMore = 0,
}: ReviewTimelineProps) {
	return (
		<ItemScope items={reviews.map(({ review }) => review.item.reference)}>
			<Timeline
				loop={false}
				className="w-full"
				aria-label="Reviews"
				aria-busy={loadingMore > 0 || undefined}
			>
				{reviews.map((review, index) => (
					<ReviewCard
						key={review.review.id}
						review={review}
						ownEvidence={ownEvidence}
						renderFeedback={renderFeedback}
						renderObservation={renderObservation}
						showPracticeName={showPracticeName}
						openOnArrival={openOnArrival}
						selectedResultId={selectedResultId}
						marksSearchMatches={marksSearchMatches}
						tailContinues={continues && index === reviews.length - 1}
					/>
				))}
				{Array.from({ length: loadingMore }, (_, index) => (
					<TimelineItemSkeleton key={index} />
				))}
			</Timeline>
		</ItemScope>
	);
}
