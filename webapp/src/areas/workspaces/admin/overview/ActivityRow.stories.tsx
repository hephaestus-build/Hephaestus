import { WorkflowIcon } from "lucide-react";
import preview from "#.storybook/preview";
import { ActivityRow } from "./ActivityRow";
import { activityPeriod } from "./overview-activity-fixtures";

const { overview } = activityPeriod("first", "7d");
const meta = preview.meta({
	component: ActivityRow,
	args: {
		label: "Reviews",
		icon: WorkflowIcon,
		value: "1",
		timeline: overview,
		rows: overview.buckets.map(({ start, reviews }) => ({
			start: start.getTime(),
			count: reviews,
		})),
		children: "1 running",
	},
	decorators: [
		(Story) => (
			<div className="@container">
				<Story />
			</div>
		),
	],
});
/** Inspect the day with a pointer, touch or the arrow keys. Leaving the chart restores the period view. */
export const FirstReview = meta.story({});
