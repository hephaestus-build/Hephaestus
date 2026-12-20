import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { reviewItem } from "@/areas/reviews/admin/practice-reviews/fixtures";
import { RecordTimeCell } from "@/areas/reviews/practice-trace/RecordTable";
import { TableRow } from "@/components/ui/table";
import { formatWeekdayDay } from "@/lib/dates";
import { expectNoPageOverflow, expectWithinViewport } from "@/stories/reflow";
import { earlierToday, minutesBefore } from "@/stories/story-clock";

import { ReviewDayTable, ReviewItemCell } from "./ReviewDayTable";

const sampleReview = { item: reviewItem, at: earlierToday(30) };

const meta = preview.meta({
	component: ReviewDayTable<typeof sampleReview>,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		"aria-label": "Reviews of your work",
		columns: [],
		reviews: [sampleReview],
		dateOf: (review) => review.at,
		reviewKey: (review) => review.item.label,
		renderRow: (review) => (
			<TableRow variant="static">
				<RecordTimeCell at={review.at} />
				<ReviewItemCell item={review.item} linked={false} />
			</TableRow>
		),
		empty: "No reviews yet.",
	},
});

export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const table = within(canvas.getByRole("table", { name: "Reviews of your work" }));
		const day = table.getByText(formatWeekdayDay(sampleReview.at, minutesBefore(0)));
		const work = table.getByRole("cell", { name: /Pull request #1423/u });
		await expectNoPageOverflow();
		await expect(day).toHaveAttribute("scope", "rowgroup");
		await expectWithinViewport(day);
		await expectWithinViewport(work);
	},
});
