import { type ComponentProps, useState } from "react";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import {
	expectNoPageOverflow,
	expectReachableControls,
	expectReachableInlineLinks,
} from "@/stories/reflow";

import type { ProfileReview } from "@/api/types.gen";
import { ownFeedbackRows } from "@/stories/feedback-rows";
import {
	detailReview,
	listedResult,
	reviewRef,
	searchedAndFoundNothing,
} from "@/stories/practice-detail-story-mock-data";
import { conversation } from "@/stories/practice-profile-story-mock-data";
import { inStoryYear } from "@/stories/story-clock";

import { ReviewTimeline } from "./ReviewTimeline";

const THREAD_REVIEW = "00000000-0000-0000-0000-000000000201";

const reviews: ProfileReview[] = [
	detailReview,
	{
		review: reviewRef(THREAD_REVIEW, conversation("#releases"), inStoryYear("08-28T14:03")),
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
	args: { reviews, renderFeedback: ownFeedbackRows() },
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

/**
 * Each review is one event with one tab stop. Arrow keys move between reviews, Tab goes from a review
 * to the links and buttons in it, and an arrow key pressed on one of them stays with it.
 */
export const KeyboardAcrossReviews = meta.story({
	play: async ({ canvas, userEvent }) => {
		const timeline = canvas.getByRole("list", { name: "Reviews" });
		// A review's own rows are list items too, so take only the timeline's events.
		const [newest, earlier] = timeline.querySelectorAll<HTMLElement>(":scope > [role=listitem]");
		if (newest === undefined || earlier === undefined) {
			throw new Error("Expected two reviews.");
		}
		// The review is named by the work it reviewed and described by its day.
		await expect(newest).toHaveAccessibleName("#902");
		await expect(earlier).toHaveAccessibleName("#releases");
		await expect(earlier).toHaveAccessibleDescription("28 Aug 2:03 pm");
		await expect(
			[...timeline.querySelectorAll<HTMLElement>(":scope > [role=listitem]")].filter(
				(review) => review.tabIndex === 0,
			),
		).toHaveLength(1);

		/** Tab walks every link and button in a review, in order; an arrow key on one leaves focus there. */
		const walk = async (review: HTMLElement) => {
			const controls = [...review.querySelectorAll<HTMLElement>("a[href], button")];
			await expect(controls.length).toBeGreaterThan(0);
			for (const control of controls) {
				await userEvent.tab();
				await expect(control).toHaveFocus();
				await userEvent.keyboard("{ArrowUp}");
				await expect(control).toHaveFocus();
			}
			// Shift+Tab walks back to the review itself, where the arrows move again.
			for (const _control of controls) {
				await userEvent.tab({ shift: true });
			}
			await expect(review).toHaveFocus();
		};

		await userEvent.tab();
		await expect(newest).toHaveFocus();
		await expect(newest.querySelector("a[href]")).not.toBeNull();
		await walk(newest);
		await userEvent.keyboard("{ArrowDown}");
		await expect(earlier).toHaveFocus();
		await walk(earlier);
		await userEvent.keyboard("{ArrowUp}");
		await expect(newest).toHaveFocus();
		// The list does not wrap: Down on the last loaded review stays there, since earlier reviews load below.
		await userEvent.keyboard("{End}");
		await expect(earlier).toHaveFocus();
		await userEvent.keyboard("{ArrowDown}");
		await expect(earlier).toHaveFocus();
	},
});
