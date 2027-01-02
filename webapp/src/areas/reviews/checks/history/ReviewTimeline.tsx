import type { ReactNode } from "react";
import type { OwnFeedbackRef, CheckList } from "@/api/types.gen";
import { ItemScope } from "@/domain/items/ItemReference";

import { Timeline } from "@/components/ui/timeline";

import type { ReviewEntry } from "@/areas/reviews/runs/reviews";
import { ReviewCard } from "./ReviewCard";
import { TimelineItemSkeleton } from "./TimelineItem";

export interface ReviewTimelineProps {
	/** Only the signed-in reader's own checks may offer native context. */
	ownEvidence?: boolean;
	reviews: ReviewEntry[];
	/** The reader's feedback under each review's checks; see `ReviewCard`. */
	renderFeedback?: (feedback: OwnFeedbackRef[]) => ReactNode;
	/** Route-owned, lazy detail for one check. */
	renderCheck?: (result: CheckList) => ReactNode;
	/** Off on a practice's own level, where every row is that practice and no row repeats it. */
	showPracticeName?: boolean;
	/**
	 * Whether a result arrives open; without it every one does, a feed the reader skims for what it
	 * found. A practice's own level opens one row by its rule (`practice-profile/check-filter.ts`).
	 */
	openOnArrival?: (result: CheckList) => boolean;
	/** The check a link asked for, which its row marks as selected. */
	selectedCheckId?: string;
	/** True while the search narrows the history: every check shown matched it and wears the bar. */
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
	renderCheck,
	showPracticeName = true,
	openOnArrival,
	selectedCheckId,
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
						renderCheck={renderCheck}
						showPracticeName={showPracticeName}
						openOnArrival={openOnArrival}
						selectedCheckId={selectedCheckId}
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
