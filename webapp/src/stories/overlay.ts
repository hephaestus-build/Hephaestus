import { expect, waitFor } from "storybook/test";

import { nextFrame } from "@/test/async";

/**
 * The six popups that UI SDK places beside a trigger, open, by the `data-slot` each one carries.
 * Spelled out rather than matched loosely, so an open dialog, which is not placed beside anything, is
 * not mistaken for one, and a closed tooltip that UI SDK keeps in the page is skipped.
 */
export const POSITIONED_POPUPS = [
	"popover-content",
	"hover-card-content",
	"tooltip-content",
	"menu-content",
	"select-content",
	"combobox-content",
]
	.map((slot) => `[data-slot='${slot}'][data-open]`)
	.join(", ");

/**
 * Every enter animation currently running on `element` or on anything it sits inside.
 *
 * The ancestors are the point: a popup fades *itself* in, so the animation belongs to the popup
 * while the thing being asserted on is usually a `<dt>` or a `<p>` several levels down, which has no
 * animation of its own and would otherwise look settled the moment it mounts.
 */
function enteringAnimationsOf(element: Element): Animation[] {
	return document.getAnimations().filter(({ effect, timeline }) => {
		// A scroll-driven animation, such as a scroll fade, follows its scroller and never finishes.
		if (!(effect instanceof KeyframeEffect) || timeline !== document.timeline) {
			return false;
		}
		return effect.target instanceof Element && effect.target.contains(element);
	});
}

/**
 * `toBeVisible()` on something inside a just-opened overlay, once the overlay has actually arrived.
 *
 * Every story gives every animation zero time (`.storybook/preview.tsx`), so a keyframe fade
 * has no transparent frame there. Two cases remain. UI SDK stamps `data-starting-style` on a popup
 * for the first frame it is open and clears it after. Where the styles it selects hold the popup
 * at `opacity: 0`, as the drawer's do under reduced motion, an assertion inside that frame reads the
 * transparent ancestor and fails. The attribute is a lifecycle marker, not a duration, so zero time
 * does not remove it. A story that opts back into real time with `withAnimationTime` also has running
 * enter animations. This waits for the attribute to clear and then for whatever animation it handed
 * off to.
 *
 * For the popup element itself rather than its contents, see `settledPopup`.
 */
export async function expectSettledVisible(element: HTMLElement): Promise<void> {
	await waitFor(() => {
		void expect(
			element.closest("[data-starting-style]"),
			"Still inside the overlay's starting-style frame, where everything in it is transparent.",
		).toBeNull();
	});
	await waitFor(() => {
		// Re-read the live animations rather than wait on a stale snapshot: an idle animation
		// has no finish to await, and a replacement must settle before its box is measured.
		const entering = enteringAnimationsOf(element).filter(
			(animation) => animation.playState !== "finished" && animation.playState !== "idle",
		);
		void expect(
			entering.map((animation) => ({ state: animation.playState, time: animation.currentTime })),
			"The overlay still has an unfinished enter animation.",
		).toEqual([]);
		void expect(element.closest("[data-starting-style]")).toBeNull();
		void expect(element).toBeVisible();
	});
}

/**
 * The panel is what a press at its centre reaches: no backdrop, and no level that has left, covers
 * it. A panel shown outside the top layer sits under its own backdrop, which `toBeVisible()` cannot
 * see.
 */
export async function expectPanelOnTop(panel: HTMLElement): Promise<void> {
	const box = panel.getBoundingClientRect();
	const hit = document.elementFromPoint(box.left + box.width / 2, box.top + box.height / 2);
	const reached = hit instanceof HTMLElement ? (hit.dataset.slot ?? hit.tagName) : "nothing";
	await expect(
		hit !== null && panel.contains(hit),
		`A press at the centre of the panel reaches ${reached}.`,
	).toBe(true);
}

/**
 * The one open positioned popup, once it has landed — for the measuring assertions, which need the
 * box rather than a query hit, and would read a mid-flight `scale(.95)` as a popup that fits.
 */
export async function settledPopup(): Promise<HTMLElement> {
	const popup = await waitFor(() => {
		const open = document.querySelector<HTMLElement>(POSITIONED_POPUPS);
		if (open == null) {
			throw new Error("No overlay is open, so measuring the page would prove nothing.");
		}
		return open;
	});
	await expectSettledVisible(popup);
	return popup;
}

/**
 * The top drawer level, once every level in the stack has landed. A level is a popup but not
 * positioned, so `settledPopup` above cannot see it, and it arrives over a transition rather than
 * being simply present — a play that measures the panel has to wait for it rather than take the
 * first query hit. A story that opens a stack waits for every level in it.
 */
export async function settledDrawerPanel(): Promise<HTMLElement> {
	let top = await waitFor(topDrawerLevel);
	let settled = 0;
	while (drawerLevels().length > settled) {
		const levels = drawerLevels();
		for (const level of levels.slice(settled)) {
			await expectSettledVisible(level);
		}
		settled = levels.length;
		// A level opens inside the one under it once that one is open, so the next comes a frame later.
		await nextFrame();
		top = topDrawerLevel();
	}
	return top;
}

const drawerLevels = () => [
	...document.querySelectorAll<HTMLElement>('[data-slot="drawer-content"]'),
];

function topDrawerLevel(): HTMLElement {
	const top = drawerLevels().at(-1);
	if (top === undefined) {
		throw new Error("No drawer level is open, so there is no panel to measure.");
	}
	return top;
}

/**
 * The mirror of `expectSettledVisible`: UI SDK keeps a popup mounted through its exit animation, so
 * `open={false}` is not "gone" and an assertion taken on the next frame passes on a dialog that
 * never leaves.
 */
export async function expectDismissed(role: "dialog" | "alertdialog" = "dialog"): Promise<void> {
	await waitFor(() => {
		void expect(
			document.querySelector(`[role='${role}']`),
			"The overlay is still mounted; a dismissal that only flips `open` is not a dismissal.",
		).toBeNull();
	});
}
