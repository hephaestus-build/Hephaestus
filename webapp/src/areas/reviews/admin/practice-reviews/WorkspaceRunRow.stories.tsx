import preview from "#.storybook/preview";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { Table, TableBody } from "@/components/ui/table";
import { withStandardPage } from "@/stories/decorators";
import { busyReviewQueue, reviewQueueHead } from "./fixtures";
import { reviewLevel } from "./review-levels";
import { WorkspaceRunRow } from "./WorkspaceRunRow";

const meta = preview.meta({
	component: WorkspaceRunRow,
	decorators: [
		(Story) => (
			<Table>
				<TableBody>
					<Story />
				</TableBody>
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
/** The subject comes from the work. The requester is a different role. */
export const Review = meta.story({});
export const Delayed = meta.story({
	args: { item: { ...reviewQueueHead.waitingLong, delayReason: "MODEL_POOL" } },
});
export const Testing = meta.story({
	args: { item: { ...reviewQueueHead.runningShort, operation: "CALIBRATION" } },
});
export const BudgetHold = meta.story({ args: { item: reviewQueueHead.scanJob } });
