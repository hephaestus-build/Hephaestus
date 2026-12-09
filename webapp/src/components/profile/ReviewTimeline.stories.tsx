import { type ComponentProps, useState } from "react";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import {
	expectNoPageOverflow,
	expectReachableControls,
	expectReachableInlineLinks,
} from "@/stories/reflow";

import type { ProfileReview } from "@tumaet/hephaestus-sdk/generated/types.gen";
import {
	detailReview,
	listedResult,
	reviewRef,
	searchedAndFoundNothing,
} from "@/stories/practice-detail-story-mock-data";
import { conversation } from "@/stories/practice-profile-story-mock-data";
import { daysBefore } from "@/stories/story-clock";

import { ReviewTimeline } from "./ReviewTimeline";

const THREAD_REVIEW = "00000000-0000-0000-0000-000000000201";

const reviews: ProfileReview[] = [
	detailReview,
	{
		review: reviewRef(THREAD_REVIEW, conversation("#releases"), daysBefore(5)),
		positionOnWork: 1,
		totalOnWork: 1,
		results: [
			{
				...listedResult(searchedAndFoundNothing),
				id: "00000000-0000-0000-0000-000000000202",
				reviewId: THREAD_REVIEW,
				practiceSlug: "asks-answerable-questions",
				practiceName: "Ask questions a teammate can answer",
				summary: "The question leaves out the attempted fix",
			},
		],
		feedback: [],
	},
];

const meta = preview.meta({
	component: ReviewTimeline,
	tags: ["autodocs"],
	parameters: { layout: "padded" },
	args: { reviews },
});

export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		const newest = canvas.getByRole("button", { name: /The refactor and the fix/u });
		const earlier = canvas.getByRole("button", { name: /The question leaves out/u });
		await expect(newest).toHaveAttribute("aria-expanded", "true");
		await expect(earlier).toHaveAttribute("aria-expanded", "true");
		await expect(canvas.getAllByRole("list", { name: "Problems" })).toHaveLength(2);
		await expect(canvas.getByText("Ask questions a teammate can answer")).toBeVisible();
		await userEvent.click(earlier);
		await expect(earlier).toHaveAttribute("aria-expanded", "false");
		await expect(canvas.getAllByRole("list", { name: "Problems" })).toHaveLength(1);
	},
});

export const OnThePracticeLevel = meta.story({
	// The practice level opens one row on arrival, the newest (`observation-filter.ts`).
	args: {
		showPracticeName: false,
		openOnArrival: (result) => result.id === detailReview.results[0]?.id,
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.queryByText("Ask questions a teammate can answer")).not.toBeInTheDocument();
		await expect(canvas.getByText("The question leaves out the attempted fix")).toBeVisible();

		const newest = canvas.getByRole("button", { name: /The refactor and the fix/u });
		const earlier = canvas.getByRole("button", { name: /The question leaves out/u });
		await expect(newest).toHaveAttribute("aria-expanded", "true");
		await expect(earlier).toHaveAttribute("aria-expanded", "false");

		await userEvent.click(earlier);
		await expect(earlier).toHaveAttribute("aria-expanded", "true");
		await expect(newest).toHaveAttribute("aria-expanded", "true");
	},
});

export const Empty = meta.story({
	args: { reviews: [] },
	play: async ({ canvas }) => {
		await expect(canvas.queryAllByRole("listitem")).toHaveLength(0);
	},
});

function MovingTarget(args: ComponentProps<typeof ReviewTimeline>) {
	const [target, setTarget] = useState(detailReview.results[0]?.id);
	return (
		<>
			<button type="button" onClick={() => setTarget("00000000-0000-0000-0000-000000000202")}>
				Move the target
			</button>
			<ReviewTimeline {...args} openOnArrival={(result) => result.id === target} />
		</>
	);
}

/**
 * The row the rule opens moves when a filter or a link moves its target: the new target opens and
 * the old one closes, though both rows stay in the list.
 */
export const ArrivalTargetMoves = meta.story({
	args: { showPracticeName: false },
	render: (args) => <MovingTarget {...args} />,
	play: async ({ canvas, userEvent }) => {
		const newest = canvas.getByRole("button", { name: /The refactor and the fix/u });
		await expect(newest).toHaveAttribute("aria-expanded", "true");
		await userEvent.click(canvas.getByRole("button", { name: "Move the target" }));
		await expect(canvas.getByRole("button", { name: /The question leaves out/u })).toHaveAttribute(
			"aria-expanded",
			"true",
		);
		await expect(canvas.getByRole("button", { name: /The refactor and the fix/u })).toHaveAttribute(
			"aria-expanded",
			"false",
		);
	},
});

export const Reflow = meta.story({
	...Default.input,
	globals: { viewport: { value: "reflow" } },
	parameters: { chromatic: { viewports: [320] } },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		await expectReachableControls([
			canvas.getByRole("button", { name: /The refactor and the fix/u }),
			canvas.getByRole("button", { name: /The question leaves out/u }),
		]);
		await expectReachableInlineLinks(canvas.getAllByRole("link", { name: /\S/u }));
	},
});
