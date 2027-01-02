import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { ItemRef } from "@/api/types.gen";

import { TableRow } from "@/components/ui/table";
import { formatWeekdayDay } from "@/lib/dates";
import {
	reviewItem,
	outlineDocument,
	slackConversation,
	gitlabMergeRequest,
} from "@/mocks/fixtures/review-items";
import { RecordTimeCell } from "@/modules/reviews/history/shared/RecordTimeCell";
import { expectNoPageOverflow, expectWithinViewport } from "@/stories/reflow";
import { earlierToday, minutesBefore } from "@/stories/story-clock";

import { ReviewItemCell } from "@/modules/reviews/history/shared/ReviewItemCell";
import { ReviewDayTable } from "./ReviewDayTable";

const sampleReview: { item: ItemRef; at: Date } = { item: reviewItem, at: earlierToday(30) };

const meta = preview.meta({
	component: ReviewDayTable<typeof sampleReview>,
	parameters: { layout: "padded" },
	args: {
		"aria-label": "Reviews of your work",
		columns: [],
		reviews: [sampleReview],
		dateOf: (review) => review.at,
		reviewKey: (review) => review.item.id,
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
		const work = table.getByRole("cell", { name: /#1423/u });
		await expectNoPageOverflow();
		await expect(day).toHaveAttribute("scope", "rowgroup");
		await expectWithinViewport(day);
		await expectWithinViewport(work);
	},
});

export const MixedWork = meta.story({
	args: {
		reviews: [
			sampleReview,
			...[gitlabMergeRequest, slackConversation, outlineDocument].map((item) => ({
				...sampleReview,
				item,
			})),
			{
				...sampleReview,
				item: {
					...reviewItem,
					id: "removed",
					reference: {
						...reviewItem.reference,
						id: "removed",
						availability: "REMOVED",
						nativeLabel: "#37",
						title: "A retired change",
						url: undefined,
					},
				},
			},
			{
				...sampleReview,
				item: { ...reviewItem, id: "private", reference: { availability: "UNAVAILABLE" } },
			},
		],
	},
	play: async ({ canvas }) => {
		for (const text of [
			"#1423",
			"!88",
			"#engineering",
			"Runbook: restoring a workspace from backup",
			"Work unavailable",
		]) {
			await expect(canvas.getByRole("table")).toHaveTextContent(text);
		}
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});
