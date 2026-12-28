import preview from "#.storybook/preview";
import { busyReviewQueue, reviewQueueHead } from "@/areas/reviews/admin/practice-reviews/fixtures";
import { reviewLevel } from "@/areas/reviews/admin/practice-reviews/review-levels";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";

import { withStandardPage } from "@/stories/decorators";
import { WorkspaceRunRow } from "./WorkspaceRunRow";

const meta = preview.meta({
	component: WorkspaceRunRow,
	decorators: [
		(Story) => (
			<ul className="@container">
				<Story />
			</ul>
		),
		withStandardPage,
	],
	args: {
		queue: busyReviewQueue,
		item: reviewQueueHead.runningLong,
		openReview: (id) => <DetailStackLink entry={reviewLevel(id)} single />,
	},
});
/** The middle tick marks the median. The end of the track marks the 90th percentile. */
export const Review = meta.story({
	args: { stage: { name: "REVIEW", amount: 1, median: 120, p90: 480 } },
});
export const Delayed = meta.story({
	args: { item: { ...reviewQueueHead.waitingLong, delayReason: "MODEL_POOL" } },
});
export const Testing = meta.story({
	args: { item: { ...reviewQueueHead.runningShort, operation: "CALIBRATION" } },
});
export const BudgetHold = meta.story({ args: { item: reviewQueueHead.scanJob } });
