import { WorkflowIcon } from "lucide-react";
import { expect, screen } from "storybook/test";
import preview from "#.storybook/preview";
import { Spinner } from "@/components/ui/spinner";
import { activityPeriod } from "@/stories/overview-activity-fixtures";
import { ActivityRow } from "./ActivityRow";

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

/** A fall in volume has no success or failure meaning. Focus the change to read its baseline. */
export const FewerReviews = meta.story({
	args: { align: "start", comparison: { current: 1, prior: 3, period: "the previous 7 days" } },
	play: async ({ canvas, userEvent }) => {
		const change = canvas.getByRole("button", { name: "Reviews, down 2" });
		await userEvent.tab();
		await expect(change).toHaveFocus();
		await expect(await screen.findByText("3 in the previous 7 days")).toBeVisible();
		await userEvent.keyboard("{Escape}");
	},
});
