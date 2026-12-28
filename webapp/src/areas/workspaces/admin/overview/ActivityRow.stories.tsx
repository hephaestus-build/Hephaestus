import { WorkflowIcon } from "lucide-react";
import preview from "#.storybook/preview";
import { Spinner } from "@/components/ui/spinner";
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
		children: (
			<span className="inline-flex items-center gap-1.5">
				<Spinner className="size-3.5" />1 running
			</span>
		),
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
