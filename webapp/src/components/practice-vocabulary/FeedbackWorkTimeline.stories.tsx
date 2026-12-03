import { expect, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { NEW_FEEDBACK_CARD } from "@/stories/practice-feedback-cards-story-mock-data";
import { pullRequest } from "@/stories/practice-profile-story-mock-data";
import {
	expectNoPageOverflow,
	expectReachableControls,
	horizontalScrollParentOf,
} from "@/stories/reflow";
import { inStoryYear } from "@/stories/story-clock";

import { FeedbackWorkTimeline } from "./FeedbackWorkTimeline";
import { timelinePieces } from "./practice-feedback-timeline";

const pieces = timelinePieces(NEW_FEEDBACK_CARD.reviewedWork, NEW_FEEDBACK_CARD.cleanWork);

const meta = preview.meta({
	component: FeedbackWorkTimeline,
	tags: ["autodocs"],
	args: {
		pieces,
		cleanKeys: new Set<string>(),
		createdAt: NEW_FEEDBACK_CARD.timestamp,
		earlier: 0,
		missing: 3,
	},
});

export const LinkedWork = meta.story({
	play: async ({ canvas, userEvent }) => {
		const list = within(canvas.getByRole("list", { name: "Where it happened" }));
		const first = list.getByRole("link", { name: /(?:^|\s)#17(?:\s|$)/u });
		await userEvent.tab();
		await expect(first).toHaveFocus();
		await userEvent.tab();
		await expect(list.getByRole("link", { name: /(?:^|\s)#20(?:\s|$)/u })).toHaveFocus();
	},
});

export const WorkWithoutLinks = meta.story({
	args: {
		pieces: pieces.map((piece) => ({ ...piece, ref: { ...piece.ref, url: undefined } })),
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		const timeline = canvas.getByRole("group", { name: "Reviewed work timeline" });
		const start = timeline.scrollLeft;
		await expect(start).toBeGreaterThan(0);
		await userEvent.tab();
		await expect(timeline).toHaveFocus();

		// Only browser key events can trigger native scrolling.
		if (Reflect.has(globalThis, "__vitest_browser__")) {
			const { userEvent: browserUser } = await import("vite-plus/test/browser/context");
			await browserUser.keyboard("{ArrowLeft}");
			await waitFor(async () => expect(timeline.scrollLeft).toBeLessThan(start));
			await expect(timeline).toHaveFocus();
		}
	},
});

/** Five pieces of work, two of them clean: wider than 320 px, so the timeline scrolls in its frame. */
const reflowPieces = timelinePieces(NEW_FEEDBACK_CARD.reviewedWork, [
	{ ref: pullRequest(21), date: inStoryYear("09-10T00:00") },
	{ ref: pullRequest(22), date: inStoryYear("09-11T00:00") },
]);

export const Reflow = meta.story({
	decorators: [
		(Story) => (
			<div className="px-4">
				<Story />
			</div>
		),
	],
	args: {
		pieces: reflowPieces,
		cleanKeys: new Set(
			reflowPieces.filter((piece) => piece.outcome === "MET").map((piece) => piece.key),
		),
		missing: 1,
	},
	globals: { viewport: { value: "reflow" } },
	parameters: { chromatic: { viewports: [320] } },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		const timeline = canvas.getByRole("list", { name: "Where it happened" });
		const scroller = horizontalScrollParentOf(timeline);
		await expect(scroller.scrollWidth).toBeGreaterThan(scroller.clientWidth);
		await expect(scroller.scrollLeft).toBeGreaterThan(0);

		const work = within(timeline);
		await expectReachableControls([
			work.getByRole("link", { name: /^#17\b/u }),
			work.getByRole("link", { name: /^#19\b/u }),
			work.getByRole("link", { name: /^#20\b/u }),
			work.getByRole("link", { name: /^#21\b/u }),
			work.getByRole("link", { name: /^#22\b/u }),
		]);
	},
});
