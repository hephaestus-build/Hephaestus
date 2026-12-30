import { expect, fn, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { NEW_FEEDBACK_CARD } from "@/stories/practice-feedback-cards-story-mock-data";
import { pullRequest } from "@/stories/practice-profile-story-mock-data";
import {
	expectNoPageOverflow,
	expectReachableControls,
	horizontalScrollParentOf,
} from "@/stories/reflow";
import { inStoryYear } from "@/stories/story-clock";

import { FeedbackWorkTimeline } from "@/integrations/items/FeedbackWorkTimeline";
import { timelinePieces } from "@/integrations/items/practice-feedback-timeline";

const pieces = timelinePieces(NEW_FEEDBACK_CARD.reviewedWork, NEW_FEEDBACK_CARD.cleanWork);

const meta = preview.meta({
	component: FeedbackWorkTimeline,
	args: {
		pieces,
		createdAt: NEW_FEEDBACK_CARD.timestamp,
		earlier: 0,
		missing: 3,
	},
});

/**
 * The line is one tab stop on a piece of work; Tab goes on to that piece's link, and Right moves to
 * the next piece.
 */
export const LinkedWork = meta.story({
	play: async ({ canvas, userEvent }) => {
		const list = within(canvas.getByRole("list", { name: "Where it happened" }));
		const [first, second] = list.getAllByRole("listitem");
		const firstLink = list.getByRole("link", { name: /(?:^|\s)#17(?:\s|$)/u });
		const secondLink = list.getByRole("link", { name: /(?:^|\s)#20(?:\s|$)/u });
		// A piece is named by its work and described by its day and outcome.
		await expect(first).toHaveAccessibleName("#17");
		await expect(first).toHaveAccessibleDescription(
			"28 August, needed attention, before this feedback",
		);
		await expect(first?.querySelector("time")).toHaveAttribute(
			"datetime",
			expect.stringMatching(/^\d{4}-\d\d-\d\dT/u),
		);
		await userEvent.tab();
		await expect(first).toHaveFocus();
		await userEvent.tab();
		await expect(firstLink).toHaveFocus();
		await userEvent.keyboard("{ArrowRight}");
		await expect(firstLink).toHaveFocus();
		await userEvent.tab({ shift: true });
		await userEvent.keyboard("{ArrowRight}");
		await expect(second).toHaveFocus();
		await userEvent.tab();
		await expect(secondLink).toHaveFocus();
	},
});

/** The scroll box clips what overflows it, so its padding must hold a focused piece's whole ring. */
export const FocusRingIsNotClipped = meta.story({
	play: async ({ canvas, userEvent }) => {
		const list = canvas.getByRole("list", { name: "Where it happened" });
		const scroller = list.parentElement;
		const [first] = within(list).getAllByRole("listitem");
		if (scroller === null || first === undefined) {
			throw new Error("Expected the timeline's box and a piece.");
		}
		await userEvent.tab();
		await expect(first).toHaveFocus();
		const style = getComputedStyle(first);
		// The ring is a box-shadow: offsets, blur, then the spread; the outline sits inside it.
		const spread = Math.max(
			...style.boxShadow
				.split(/,(?![^(]*\))/u)
				.map((shadow) => Number.parseFloat(shadow.match(/-?[\d.]+px/gu)?.[3] ?? "0")),
		);
		await expect(spread).toBe(3);
		const box = scroller.getBoundingClientRect();
		const piece = first.getBoundingClientRect();
		await expect(piece.top - box.top).toBeGreaterThanOrEqual(spread);
		await expect(box.bottom - piece.bottom).toBeGreaterThanOrEqual(spread);
	},
});

/** Only the work since the feedback leaves out "before this feedback"; its description is the day and outcome alone. */
export const WorkSinceTheFeedback = meta.story({
	args: { createdAt: inStoryYear("09-01T00:00") },
	play: async ({ canvas }) => {
		const list = within(canvas.getByRole("list", { name: "Where it happened" }));
		const [first, second] = list.getAllByRole("listitem");
		await expect(first).toHaveAccessibleDescription(
			"28 August, needed attention, before this feedback",
		);
		await expect(second).toHaveAccessibleName("#20");
		await expect(second).toHaveAccessibleDescription("3 September, needed attention");
	},
});

/** Work with no link and no button: the pieces themselves take the tab stop and the arrow keys. */
export const WorkWithoutLinks = meta.story({
	args: {
		pieces: pieces.map((piece) => ({
			...piece,
			ref: { ...piece.ref, reference: { availability: "UNAVAILABLE" as const } },
		})),
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		const list = canvas.getByRole("list", { name: "Where it happened" });
		const scroller = list.parentElement;
		const items = within(list).getAllByRole("listitem");
		const [first, second] = items;
		if (scroller === null) {
			throw new Error("Expected the timeline's box.");
		}
		// The line opens at its newest end, and has no tab stop of its own.
		await expect(scroller.scrollLeft).toBeGreaterThan(0);
		await expect(scroller).not.toHaveAttribute("tabindex");
		await expect(within(list).queryByRole("link")).toBeNull();
		await userEvent.tab();
		await expect(first).toHaveFocus();
		await userEvent.keyboard("{ArrowRight}");
		await expect(second).toHaveFocus();
		await userEvent.keyboard("{End}");
		await expect(items.at(-1)).toHaveFocus();
		// A piece that takes focus scrolls into view, so the end of the line shows its last piece.
		const box = scroller.getBoundingClientRect();
		const end = items.at(-1)?.getBoundingClientRect();
		await expect(end?.right).toBeLessThanOrEqual(box.right + 1);
		await userEvent.keyboard("{Home}");
		await expect(first).toHaveFocus();
		await expect(first?.getBoundingClientRect().left).toBeGreaterThanOrEqual(box.left - 1);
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
		await expect(getComputedStyle(scroller).maskImage).not.toBe("none");
		within(timeline)
			.getByRole("link", { name: /^#22\b/u })
			.focus();
		await expect(getComputedStyle(scroller).maskImage).toBe("none");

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

/** The line in a box wide enough to hold it, which a play function then narrows. */
function openWide(list: HTMLElement) {
	const scroller = list.parentElement;
	const frame = scroller?.parentElement;
	if (!scroller || !frame) {
		throw new Error("Expected the timeline's box and its frame.");
	}
	return { scroller, narrow: () => (frame.style.width = "18rem") };
}

async function expectNewestAfterNarrowing(list: HTMLElement) {
	const { scroller, narrow } = openWide(list);
	await expect(scroller.scrollWidth).toBeLessThanOrEqual(scroller.clientWidth);
	narrow();
	// A right-to-left box counts down from zero, so the distance scrolled is the magnitude.
	await waitFor(async () => {
		await expect(Math.abs(scroller.scrollLeft)).toBeGreaterThan(0);
	});
	await expect(Math.abs(scroller.scrollLeft) + scroller.clientWidth).toBeGreaterThanOrEqual(
		scroller.scrollWidth - 1,
	);
}

/** A window that becomes narrow after the line has opened, as a turned phone does: it stays at its newest work. */
export const NarrowedAfterOpening = meta.story({
	args: Reflow.input.args,
	decorators: [
		(Story) => (
			<div className="w-[72rem]">
				<Story />
			</div>
		),
	],
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ canvas }) => {
		await expectNewestAfterNarrowing(canvas.getByRole("list", { name: "Where it happened" }));
	},
});

/** The same in right-to-left text, where the newest work is at the left. */
export const NarrowedRightToLeft = meta.story({
	args: Reflow.input.args,
	decorators: [
		(Story) => (
			<div className="w-[72rem]" dir="rtl">
				<Story />
			</div>
		),
	],
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ canvas }) => {
		await expectNewestAfterNarrowing(canvas.getByRole("list", { name: "Where it happened" }));
	},
});

/** A reader who is on an older piece keeps it in place when the window becomes narrow. */
export const NarrowedWithFocus = meta.story({
	args: Reflow.input.args,
	decorators: [
		(Story) => (
			<div className="w-[72rem]">
				<Story />
			</div>
		),
	],
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ canvas }) => {
		const list = canvas.getByRole("list", { name: "Where it happened" });
		const { scroller, narrow } = openWide(list);
		const [oldest] = within(list).getAllByRole("link");
		oldest?.focus();
		await expect(oldest).toHaveFocus();
		narrow();
		await waitFor(async () => {
			await expect(scroller.scrollWidth).toBeGreaterThan(scroller.clientWidth);
		});
		// Resize observers report before the next paint; two frames are past it.
		const painted = fn();
		requestAnimationFrame(() => {
			requestAnimationFrame(painted);
		});
		await waitFor(async () => {
			await expect(painted).toHaveBeenCalled();
		});
		await expect(scroller.scrollLeft).toBe(0);
	},
});
