import { expect, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { NEW_FEEDBACK_CARD } from "@/stories/practice-feedback-cards-story-mock-data";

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
