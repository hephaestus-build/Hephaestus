import preview from "#.storybook/preview";
import { busyReviewQueue, reviewQueueHead } from "@/areas/reviews/admin/practice-reviews/fixtures";
import { reviewLevel } from "@/areas/reviews/admin/practice-reviews/review-levels";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { Table } from "@/components/ui/table";
import { withStandardPage } from "@/stories/decorators";
import { WorkspaceRunRow } from "./WorkspaceRunRow";

const meta = preview.meta({
	component: WorkspaceRunRow,
	decorators: [
		(Story) => (
			<Table>
				<Story />
			</Table>
		),
		withStandardPage,
	],
	args: {
		queue: busyReviewQueue,
		item: reviewQueueHead.runningLong,
		openReview: (id) => <DetailStackLink entry={reviewLevel(id)} single />,
	},
});
/** The requester and the subject are separate. The running indicator stays still with reduced motion. */
export const Review = meta.story({});
export const Delayed = meta.story({
	args: { item: { ...reviewQueueHead.waitingLong, delayReason: "MODEL_POOL" } },
});
export const Testing = meta.story({
	args: { item: { ...reviewQueueHead.runningShort, operation: "CALIBRATION" } },
});
export const BudgetHold = meta.story({ args: { item: reviewQueueHead.scanJob } });
