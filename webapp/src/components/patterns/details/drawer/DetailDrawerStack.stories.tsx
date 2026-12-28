import { useState } from "react";
import { flushSync } from "react-dom";
import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { DetailDrawerHeader } from "@/components/patterns/details/drawer/DetailDrawerHeader";
import { Button } from "@/components/ui/button";
import { DrawerBody, DrawerDescription, DrawerFooter, DrawerTitle } from "@/components/ui/drawer";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectTrigger, SelectValue } from "@/components/ui/select";
import { withAnimationTime } from "@/stories/animation-time";
import { withPageBehind } from "@/stories/decorators";
import { expectPanelOnTop, expectSettledVisible, settledDrawerPanel } from "@/stories/overlay";
import { Stateful } from "@/stories/stateful";
import { nextFrame } from "@/test/async";

import type { DetailStackEntry } from "./detail-stack";
import { type DetailDrawerLevel, DetailDrawerStack } from "./DetailDrawerStack";

function stackHeader(level: DetailDrawerLevel) {
	return {
		nested: level.nested,
		current: `Level ${level.depth + 1}`,
		path: {
			behind: [
				{ label: "Practice profile", depth: 0 },
				...Array.from({ length: level.depth }, (_, index) => ({
					label: `Level ${index + 1}`,
					depth: index + 1,
				})),
			],
			onClose: level.closeTo,
		},
	};
}

const popups = () => [...document.querySelectorAll<HTMLElement>('[data-slot="drawer-content"]')];

/** The level at `depth`, so a story that has fewer open than it expects says which. */
const popupAt = (depth: number): HTMLElement => {
	const popup = popups()[depth];
	if (!popup) {
		throw new Error(`Expected at least ${depth + 1} open drawer level(s).`);
	}
	return popup;
};

/** The page beside the panel, which is what a dismissing press lands on. */
const pageBesideThePanel = (): Element => {
	const page = document.elementFromPoint(20, 200);
	if (!page) {
		throw new Error("Nothing is under the point beside the panel.");
	}
	return page;
};

const meta = preview.meta({
	component: DetailDrawerStack,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withPageBehind],
	args: {
		stack: [{ kind: "practice", id: "describe-what-and-why" }],
		onClose: fn(),
		children: (entry, level) => (
			<>
				<DetailDrawerHeader {...stackHeader(level)}>
					<div className="min-w-0 flex-1 space-y-0.5">
						<DrawerTitle>{`${entry.kind} · ${entry.id}`}</DrawerTitle>
						<DrawerDescription>{`Level ${level.depth + 1}`}</DrawerDescription>
					</div>
				</DetailDrawerHeader>
				<DrawerBody>
					<p className="text-sm text-muted-foreground">
						Whatever this level is about. The page that opened it is still mounted behind, and stays
						readable in the column the stack leaves showing.
					</p>
				</DrawerBody>
				<DrawerFooter>
					<Button>Primary action</Button>
				</DrawerFooter>
			</>
		),
	},
	argTypes: {
		// Neither takes a useful control: one is an array of records, the other a render prop that
		// the story would break by editing.
		stack: { control: false },
		children: { control: false },
	},
	// Stateful so a dismiss actually dismisses. A frozen `stack` with an `fn()` leaves Escape, an
	// outside press and the header control all looking broken while nothing is wrong.
	render: (args) => (
		<Stateful initial={args.stack}>
			{(stack, setStack) => (
				<DetailDrawerStack
					{...args}
					stack={stack}
					onClose={(depth) => {
						args.onClose(depth);
						setStack(stack.slice(0, depth));
					}}
				/>
			)}
		</Stateful>
	),
});

export const OneLevel = meta.story({
	play: async () => {
		await expectSettledVisible(await screen.findByText("practice · describe-what-and-why"));
		await expect(popups()).toHaveLength(1);
	},
});

/**
 * The body scrolls, so Tab stops on it. It is a region with the level's title as its name, so a
 * screen reader says which level the reader scrolls.
 */
export const BodyIsNamedByTheTitle = meta.story({
	play: async () => {
		await expectSettledVisible(await screen.findByText("practice · describe-what-and-why"));
		const body = screen.getByRole("region", { name: "practice · describe-what-and-why" });
		await expect(body).toHaveAttribute("tabindex", "0");
	},
});

export const DismissedLevelSlidesOut = meta.story({
	// The play reads the exit while it runs, so the exit needs its own time. Without it, the level is
	// gone a frame or two after the click, which a slow runner can take before the check.
	decorators: [withAnimationTime()],
	play: async () => {
		await expectSettledVisible(await screen.findByText("practice · describe-what-and-why"));
		const popup = popupAt(0);
		await userEvent.click(screen.getByRole("button", { name: "Close" }));
		// Still mounted and still carrying its content, animating out. Dropping it on the URL change
		// makes a dismissal vanish in one frame instead.
		await expect(popup).toHaveAttribute("data-ending-style");
		await expect(popup.textContent).toContain("practice · describe-what-and-why");
		await waitFor(async () => expect(popups()).toHaveLength(0));
	},
});

export const PerLevelDataSurvivesDismissal = meta.story({
	render: (args) => (
		<Stateful initial={args.stack}>
			{(stack, setStack) => {
				const perLevel = stack.map((entry) => ({ heading: entry.id }));
				return (
					<DetailDrawerStack
						stack={stack}
						onClose={(depth) => {
							args.onClose(depth);
							setStack(stack.slice(0, depth));
						}}
					>
						{(_entry, level) => (
							<>
								<DetailDrawerHeader {...stackHeader(level)}>
									<DrawerTitle>{perLevel[level.depth]?.heading}</DrawerTitle>
								</DetailDrawerHeader>
								<DrawerBody>
									<p className="text-sm text-muted-foreground">Level content.</p>
								</DrawerBody>
							</>
						)}
					</DetailDrawerStack>
				);
			}}
		</Stateful>
	),
	play: async ({ args }) => {
		await expectSettledVisible(await screen.findByText("describe-what-and-why"));
		await userEvent.click(screen.getByRole("button", { name: "Close" }));
		await waitFor(async () => expect(popups()).toHaveLength(0));
		await expect(args.onClose).toHaveBeenCalledWith(0);
	},
});

/** A level's own state, seeded once at mount the way an editor seeds its form from the entry. */
function DraftField() {
	const [draft, setDraft] = useState("");
	return (
		<Input aria-label="Draft" value={draft} onChange={(event) => setDraft(event.target.value)} />
	);
}

/**
 * The entry is the level. The same kind at the same depth with another id is another level,
 * mounted fresh, so a draft typed into the first never appears under the second's title — the
 * trap `webapp/AGENTS.md` § Seeding a form from props describes, which every editor level relies
 * on the stack to prevent rather than keying itself on the id.
 */
export const AnotherIdIsAnotherLevel = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	render: (args) => (
		<Stateful initial={args.stack}>
			{(stack, setStack) => (
				<DetailDrawerStack
					{...args}
					stack={stack}
					onClose={(depth) => {
						args.onClose(depth);
						setStack(stack.slice(0, depth));
					}}
				>
					{(entry, level) => (
						<>
							<DetailDrawerHeader {...stackHeader(level)}>
								<DrawerTitle>{`${entry.kind} · ${entry.id}`}</DrawerTitle>
							</DetailDrawerHeader>
							<DrawerBody>
								<DraftField />
							</DrawerBody>
							<DrawerFooter>
								{/* Inside the level, since a press on the page would dismiss it instead. */}
								<Button
									variant="outline"
									onClick={() =>
										setStack([
											...stack.slice(0, level.depth),
											{ kind: entry.kind, id: "review-ready-work" },
										])
									}
								>
									Open a sibling
								</Button>
							</DrawerFooter>
						</>
					)}
				</DetailDrawerStack>
			)}
		</Stateful>
	),
	play: async () => {
		await expectSettledVisible(await screen.findByText("practice · describe-what-and-why"));
		await userEvent.type(screen.getByRole("textbox", { name: "Draft" }), "the first level's draft");
		await userEvent.click(screen.getByRole("button", { name: "Open a sibling" }));
		await expectSettledVisible(await screen.findByText("practice · review-ready-work"));
		await expect(popups()).toHaveLength(1);
		await expect(screen.getByRole("textbox", { name: "Draft" })).toHaveValue("");
	},
});

export const PressingThePageDismisses = meta.story({
	play: async ({ args }) => {
		await expectSettledVisible(await screen.findByText("practice · describe-what-and-why"));
		// A press on the page beside the panel is the fastest way out, and the reason the panel is
		// narrower than the viewport.
		await userEvent.pointer({
			target: pageBesideThePanel(),
			coords: { clientX: 20, clientY: 200 },
			keys: "[MouseLeft]",
		});
		// Both `waitFor`: the level animates out first and the URL follows, so neither the popup
		// leaving nor the callback firing happens on the click itself.
		await waitFor(async () => expect(popups()).toHaveLength(0));
		await expect(args.onClose).toHaveBeenCalledWith(0);
	},
});

export const GuardedLevelLeavesTheSameWays = meta.story({
	args: { guardedKinds: ["practice"] },
	play: async ({ args }) => {
		await expectSettledVisible(await screen.findByText("practice · describe-what-and-why"));

		// A guarded level is not a level that refuses to be dismissed — refusing silently is
		// indistinguishable from a broken drawer. It closes on a press on the page like every other
		// level; what protects a draft is the prompt the navigation raises, which this level has none
		// of. It skips the exit animation, so `onClose` lands without one.
		await userEvent.pointer({
			target: pageBesideThePanel(),
			coords: { clientX: 20, clientY: 200 },
			keys: "[MouseLeft]",
		});
		await waitFor(async () => expect(args.onClose).toHaveBeenCalledWith(0));
	},
});

/** Jumping past a form lets the router ask about its draft before the stack changes. */
export const GuardedParent = meta.story({
	args: {
		stack: [
			{ kind: "editor", id: "draft" },
			{ kind: "reference", id: "example" },
		],
		guardedKinds: ["editor"],
		children: (entry, level) => (
			<>
				<DetailDrawerHeader {...stackHeader(level)}>
					<DrawerTitle>{entry.id}</DrawerTitle>
				</DetailDrawerHeader>
				<DrawerBody>
					{level.nested ? (
						<Button onClick={() => level.closeTo(0)}>Close every level</Button>
					) : (
						<DraftField />
					)}
				</DrawerBody>
			</>
		),
	},
	render: (args) => <DetailDrawerStack {...args} />,
	play: async ({ args }) => {
		const jump = await screen.findByRole("button", { name: "Close every level" });
		await expectSettledVisible(jump);
		await userEvent.click(jump);
		await expect(args.onClose).toHaveBeenCalledWith(0);
		await expect(popupAt(0)).toHaveAttribute("data-open");
		await expect(popupAt(1)).toHaveAttribute("data-open");
	},
});

export const ArrivesWithAnEnterTransition = meta.story({
	args: { stack: [] },
	parameters: { chromatic: { disableSnapshot: true } },
	render: (args) => (
		<Stateful initial={args.stack}>
			{(stack, setStack) => (
				<>
					<Button onClick={() => setStack([{ kind: "practice", id: "describe-what-and-why" }])}>
						Open a level
					</Button>
					<DetailDrawerStack
						{...args}
						stack={stack}
						onClose={(depth) => setStack(stack.slice(0, depth))}
					/>
				</>
			)}
		</Stateful>
	),
	play: async () => {
		// Observed rather than polled: the starting style lasts one frame, which `waitFor` steps over.
		// It is also what has to be asserted — a level mounts when its entry appears, so it mounts
		// already open, and a panel that mounts open is simply *there*, at rest, with no transition at
		// all, unless it mounts shut and opens a commit later (`useArrived`).
		// Read where the level is first shown, not where it is added: the first drawer of a page
		// mounts hidden and is shown once UI SDK has loaded its sheet code.
		let started: boolean | undefined;
		const observer = new MutationObserver(() => {
			const popup = document.querySelector<HTMLElement>('[data-slot="drawer-content"]');
			if (started === undefined && popup !== null && popup.closest("[hidden]") === null) {
				started = popup.dataset.startingStyle !== undefined;
			}
		});
		observer.observe(document.body, {
			childList: true,
			subtree: true,
			attributeFilter: ["hidden", "data-starting-style"],
		});

		await userEvent.click(screen.getByRole("button", { name: "Open a level" }));
		await expectSettledVisible(await screen.findByText("practice · describe-what-and-why"));
		observer.disconnect();
		await expect(started).toBe(true);
	},
});

/**
 * Every level is in front of the page from the moment it shows. The first drawer of a page waits
 * for UI SDK's sheet code. A level shown before that is in the page, below its content and outside
 * the top layer, where its own backdrop can dim it and take the presses meant for it.
 */
export const EveryLevelIsInFront = meta.story({
	args: { stack: [] },
	parameters: { chromatic: { disableSnapshot: true } },
	render: (args) => (
		<Stateful initial={args.stack}>
			{(stack, setStack) => (
				<>
					<Button onClick={() => setStack([{ kind: "group", id: "review-ready-work" }])}>
						Open a level
					</Button>
					<DetailDrawerStack
						{...args}
						stack={stack}
						onClose={(depth) => setStack(stack.slice(0, depth))}
					>
						{(entry, level) => (
							<>
								<DetailDrawerHeader {...stackHeader(level)}>
									<DrawerTitle>{`${entry.kind} · ${entry.id}`}</DrawerTitle>
								</DetailDrawerHeader>
								<DrawerBody>
									{level.depth === 0 && (
										<Button
											onClick={() =>
												setStack([...stack, { kind: "practice", id: "describe-what-and-why" }])
											}
										>
											Open a nested level
										</Button>
									)}
								</DrawerBody>
							</>
						)}
					</DetailDrawerStack>
				</>
			)}
		</Stateful>
	),
	play: async () => {
		// Checked where each level first shows, not only once it settles: the sheet code can load
		// before a settled check runs, and the level was in the page until then. The top layer
		// rather than a press: mid-enter, the panel can still be off its place.
		const inPage: string[] = [];
		const shown = new WeakSet<HTMLElement>();
		const observer = new MutationObserver(() => {
			for (const popup of popups()) {
				if (!shown.has(popup) && popup.closest("[hidden]") === null) {
					shown.add(popup);
					if (popup.closest(":popover-open") === null) {
						inPage.push(`level ${popup.dataset.detailDepth ?? "?"}`);
					}
				}
			}
		});
		observer.observe(document.body, {
			childList: true,
			subtree: true,
			attributeFilter: ["hidden"],
		});
		try {
			await userEvent.click(screen.getByRole("button", { name: "Open a level" }));
			await expectSettledVisible(await screen.findByText("group · review-ready-work"));
			await expectPanelOnTop(popupAt(0));
			await userEvent.click(screen.getByRole("button", { name: "Open a nested level" }));
			await expectSettledVisible(await screen.findByText("practice · describe-what-and-why"));
			await expectPanelOnTop(popupAt(1));
			await userEvent.click(within(popupAt(1)).getByRole("button", { name: "Back" }));
			await waitFor(async () => expect(popups()).toHaveLength(1));
			await expectPanelOnTop(popupAt(0));
		} finally {
			observer.disconnect();
		}
		await expect(inPage, "Shown in the page, outside the top layer").toEqual([]);
	},
});

export const DetailSizeKeepsItsPeek = meta.story({
	args: {
		stack: [
			{ kind: "group", id: "review-ready-work" },
			{ kind: "practice", id: "describe-what-and-why" },
		],
	},
	parameters: { chromatic: { disableSnapshot: true } },
	play: async () => {
		await expectSettledVisible(await screen.findByText("practice · describe-what-and-why"));
		const front = popupAt(1).getBoundingClientRect();
		const parent = popupAt(0).getBoundingClientRect();
		await expect(front.left - parent.left).toBeGreaterThanOrEqual(24);
		await expect(parent.left).toBeGreaterThanOrEqual(24);
	},
});

/**
 * The Practice profile is the reference every stack follows: each level is the same panel, so a
 * level over another covers it to the same depth and leaves the same column showing, whatever kind
 * either level is. A wide trace under a narrower sheet left twice the column showing, half of it
 * scaled-down trace, and a sheet kept on a GPU layer at rest drew its text soft.
 */
export const EveryLevelCoversToTheSameDepth = meta.story({
	args: {
		stack: [
			{ kind: "trace", id: "review:42" },
			{ kind: "feedback", id: "33333333" },
			{ kind: "practice", id: "describe-what-and-why" },
		],
	},
	parameters: { chromatic: { disableSnapshot: true } },
	play: async () => {
		await expectSettledVisible(await screen.findByText("practice · describe-what-and-why"));
		const levels = popups();
		await expect(levels).toHaveLength(3);
		// Layout widths, which the stack's step-back transform leaves alone: the depth a level covers
		// to is its width, so equal widths are equal depths.
		const widths = levels.map((popup) => popup.offsetWidth);
		await expect(new Set(widths).size).toBe(1);
		const first = popupAt(0).getBoundingClientRect().left;
		const middle = popupAt(1).getBoundingClientRect().left;
		const front = popupAt(2).getBoundingClientRect().left;
		await expect(middle - first).toBeGreaterThanOrEqual(24);
		await expect(middle - first).toBeCloseTo(front - middle);
		await expect(first).toBeGreaterThanOrEqual(24);
		const backdrops = document.querySelectorAll('[data-slot="drawer-backdrop"]');
		await expect(backdrops).toHaveLength(3);
		for (const overlay of backdrops) {
			await expect(getComputedStyle(overlay).backdropFilter).toBe("none");
		}
	},
});

export const DismissedLevelDoesNotComeBack = meta.story({
	args: {
		stack: [
			{ kind: "group", id: "review-ready-work" },
			{ kind: "practice", id: "describe-what-and-why" },
		],
	},
	parameters: { chromatic: { disableSnapshot: true } },
	render: (args) => (
		<Stateful initial={args.stack}>
			{(stack, setStack) => (
				<DetailDrawerStack
					{...args}
					stack={stack}
					// The app's `onClose` navigates, so the stack shrinks a frame or more after the exit
					// completes. Synchronous state hides the bug this story exists for.
					onClose={(depth) => {
						args.onClose(depth);
						requestAnimationFrame(() => {
							requestAnimationFrame(() => setStack(stack.slice(0, depth)));
						});
					}}
				/>
			)}
		</Stateful>
	),
	play: async () => {
		await expectSettledVisible(await screen.findByText("practice · describe-what-and-why"));
		const parent = popupAt(0);
		await userEvent.click(screen.getByRole("button", { name: "Back" }));

		// Watch every frame until the level is gone. Clearing the closing depth on the completion
		// frame re-opened it while the navigation was still in flight: it popped back in, and this
		// level snapped to its stepped-back position and animated forward a second time.
		const covered: boolean[] = [];
		for (let frame = 0; frame < 40 && popups().length > 1; frame += 1) {
			await nextFrame();
			covered.push(parent.dataset.covered !== undefined);
		}
		await waitFor(async () => expect(popups()).toHaveLength(1));
		// The level behind only ever comes forward: a re-opened level would push it back again.
		await expect(covered.slice(covered.indexOf(false)).includes(true)).toBe(false);
	},
});

/** The decision that the story's play delivers, right after the Escape and so inside the exit. */
let decide: (() => void) | undefined;
// Read through a call: the play resets `decide`, and only the click handler sets it again.
const decision = () => decide;

/**
 * A caller may swap the level in front while it is closing — a queue whose decision lands after the
 * reader pressed Escape. The level swapped in is a level of its own and opens, rather than mounting
 * into a close it never took part in, where it stayed shut and the close never finished.
 */
export const LevelSwappedInWhileClosingOpens = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	// The decision lands inside the exit, so the exit needs its own time.
	decorators: [withAnimationTime()],
	render: (args) => (
		<Stateful initial={args.stack}>
			{(stack, setStack) => (
				<DetailDrawerStack
					{...args}
					stack={stack}
					onClose={(depth) => {
						args.onClose(depth);
						setStack(stack.slice(0, depth));
					}}
				>
					{(entry, level) => (
						<>
							<DetailDrawerHeader {...stackHeader(level)}>
								<DrawerTitle>{`${entry.kind} · ${entry.id}`}</DrawerTitle>
							</DetailDrawerHeader>
							<DrawerFooter>
								{/* Answered later, as a request is: the play answers after the Escape below. */}
								<Button
									onClick={() => {
										decide = () => {
											setStack([{ kind: entry.kind, id: "review-ready-work" }]);
										};
									}}
								>
									Decide
								</Button>
							</DrawerFooter>
						</>
					)}
				</DetailDrawerStack>
			)}
		</Stateful>
	),
	play: async ({ args }) => {
		decide = undefined;
		await expectSettledVisible(await screen.findByText("practice · describe-what-and-why"));
		await userEvent.click(screen.getByRole("button", { name: "Decide" }));
		await userEvent.keyboard("{Escape}");
		await expect(decision()).toBeDefined();
		// The decision must land inside the exit: the closing level is still mounted.
		await expect(screen.queryByText("practice · describe-what-and-why")).not.toBeNull();
		decision()?.();

		// The swapped-in level mounts closed and opens a frame later (`useArrived`), so read it once it
		// has landed rather than hold the first node it rendered.
		await waitFor(async () => expect(popups()).toHaveLength(1));
		await expect(
			within(await settledDrawerPanel()).getByText("practice · review-ready-work"),
		).toBeVisible();
		await expect(args.onClose).not.toHaveBeenCalled();
	},
});

/** A press at a point of the page, on whatever is drawn there. */
async function pressAt(clientX: number, clientY: number) {
	const target = document.elementFromPoint(clientX, clientY);
	if (!target) {
		throw new Error(`Nothing is under ${clientX},${clientY}.`);
	}
	await userEvent.pointer({ target, coords: { clientX, clientY }, keys: "[MouseLeft]" });
}

/**
 * A press on a visible layer brings that layer to the front. With three levels open, a press on
 * the strip the middle level leaves showing closes the front level only; a press on the page
 * beside the stack closes every level. Reduced motion keeps the same targets.
 */
export const PressingALayerBringsItToTheFront = meta.story({
	args: {
		stack: [
			{ kind: "practices", id: "all" },
			{ kind: "group", id: "review-ready-work" },
			{ kind: "practice", id: "describe-what-and-why" },
		],
	},
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ args }) => {
		await expectSettledVisible(await screen.findByText("practice · describe-what-and-why"));
		await expect(popups()).toHaveLength(3);

		// The middle level's strip: inside its panel, left of the front panel's edge.
		const middle = popupAt(1).getBoundingClientRect();
		const front = popupAt(2).getBoundingClientRect();
		await expect(front.left).toBeGreaterThan(middle.left);
		await pressAt(middle.left + (front.left - middle.left) / 2, 200);
		await waitFor(async () => expect(popups()).toHaveLength(2));
		await expect(args.onClose).toHaveBeenLastCalledWith(2);
		await expect(popupAt(1).textContent).toContain("group · review-ready-work");

		// The page beside the stack belongs to no level and clears it.
		await pressAt(20, 200);
		await waitFor(async () => expect(popups()).toHaveLength(0));
		await expect(args.onClose).toHaveBeenLastCalledWith(0);
	},
});

/**
 * Every region a panel is built from reaches both edges of it, with nothing left over underneath.
 * The footer is the one that goes wrong quietly: written as a sticky bar inside the scrolling body
 * it inherits that body's padding, so it floats short of each edge and leaves a strip of dead space
 * below itself at the end of the scroll.
 */
export const RegionsReachThePanelEdges = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	globals: { viewport: { value: "reflow" } },
	args: {
		children: (entry, level) => (
			<>
				<DetailDrawerHeader {...stackHeader(level)}>
					<DrawerTitle>{entry.id}</DrawerTitle>
				</DetailDrawerHeader>
				<DrawerBody>
					{Array.from({ length: 20 }, (_, index) => (
						<p key={index}>Enough content that the body genuinely scrolls.</p>
					))}
				</DrawerBody>
				<DrawerFooter>
					<Button variant="outline">Cancel</Button>
					<Button>Save changes</Button>
				</DrawerFooter>
			</>
		),
	},
	play: async () => {
		await expectSettledVisible(await screen.findByText("describe-what-and-why"));
		const popup = popupAt(0);
		const panel = popup.getBoundingClientRect();
		const region = (slot: string) =>
			popup.querySelector<HTMLElement>(`[data-slot="${slot}"]`)?.getBoundingClientRect();

		// `abs`, and a tolerance only for the panel's own border: a region that hangs *outside* the
		// panel is the same defect as one that stops short of it, and a one-sided check passes it.
		const BORDER = 2;
		const flush = (value: number) => Math.abs(value) <= BORDER;
		for (const slot of ["drawer-header", "drawer-body", "drawer-footer"]) {
			const box = region(slot);
			await expect({
				slot,
				left: flush((box?.left ?? 0) - panel.left),
				right: flush(panel.right - (box?.right ?? 0)),
			}).toEqual({ slot, left: true, right: true });
		}
		await expect(flush(panel.bottom - (region("drawer-footer")?.bottom ?? 0))).toBe(true);

		// A form disables every control while it submits, and then nothing inside the scrolling
		// region is focusable — so the region itself has to be.
		await expect(popup.querySelector('[data-slot="drawer-body"]')).toHaveAttribute("tabindex", "0");
	},
});

/**
 * Closing the last level gives focus back to the control that opened it, even after a Select inside
 * the level was used: its listbox is a popup of its own, so its options must never stand in for the
 * opener.
 */
export const FocusReturnsToTheOpener = meta.story({
	args: { stack: [] },
	parameters: { chromatic: { disableSnapshot: true } },
	render: (args) => (
		<Stateful initial={args.stack}>
			{(stack, setStack) => (
				<>
					<Button
						className="m-4"
						onClick={(event) => {
							// As a level opened from the address, the drawer finds nothing focused to return to.
							event.currentTarget.blur();
							setStack([{ kind: "practice", id: "describe-what-and-why" }]);
						}}
					>
						Open level
					</Button>
					<DetailDrawerStack
						{...args}
						stack={stack}
						onClose={(depth) => setStack(stack.slice(0, depth))}
					>
						{(entry, level) => (
							<>
								<DetailDrawerHeader {...stackHeader(level)}>
									<DrawerTitle>{`${entry.kind} · ${entry.id}`}</DrawerTitle>
								</DetailDrawerHeader>
								<DrawerBody>
									<Select
										items={[
											{ value: "all", label: "All" },
											{ value: "met", label: "Met" },
										]}
										defaultValue="all"
									>
										<SelectTrigger aria-label="Outcome">
											<SelectValue />
										</SelectTrigger>
										<SelectContent aria-label="Outcome" />
									</Select>
								</DrawerBody>
							</>
						)}
					</DetailDrawerStack>
				</>
			)}
		</Stateful>
	),
	play: async () => {
		const opener = screen.getByRole("button", { name: "Open level" });
		await userEvent.click(opener);
		await expectSettledVisible(await screen.findByText("practice · describe-what-and-why"));
		await userEvent.click(screen.getByRole("combobox", { name: "Outcome" }));
		await userEvent.click(await screen.findByRole("option", { name: "Met" }));
		await waitFor(async () => expect(screen.queryByRole("listbox")).toBeNull());
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(popups()).toHaveLength(0));
		await waitFor(async () => expect(opener).toHaveFocus());
	},
});

export const Closed = meta.story({
	args: { stack: [] },
	play: async () => {
		await expect(popups()).toHaveLength(0);
	},
});

export const TwoLevels = meta.story({
	args: {
		stack: [
			{ kind: "group", id: "review-ready-work" },
			{ kind: "practice", id: "describe-what-and-why" },
		],
	},
	play: async ({ args }) => {
		await expectSettledVisible(await screen.findByText("practice · describe-what-and-why"));
		const parent = popupAt(0);
		const frontmost = popupAt(1);
		// The level behind knows it is behind, which is what drives the step-back and dim.
		await expect(parent).toHaveAttribute("data-covered");
		await expect(frontmost).not.toHaveAttribute("data-covered");
		const back = screen.getByRole("button", { name: "Back" });
		await userEvent.click(back);
		await waitFor(async () => expect(args.onClose).toHaveBeenCalledWith(1));
		await expect(await screen.findByText("group · review-ready-work")).toBeVisible();
		await waitFor(async () => expect(popups()).toHaveLength(1));
		await waitFor(async () => expect(parent.contains(document.activeElement)).toBe(true));
		await userEvent.tab();
		await expect(parent.contains(document.activeElement)).toBe(true);
	},
});

export const NestedFocusReturnsToTheOpener = meta.story({
	render: (args) => (
		<Stateful<DetailStackEntry[]> initial={[]}>
			{(stack, setStack) => (
				<>
					<Button onClick={() => setStack([{ kind: "group", id: "review-ready-work" }])}>
						Open group
					</Button>
					<DetailDrawerStack
						{...args}
						stack={stack}
						onClose={(depth) => setStack(stack.slice(0, depth))}
					>
						{(entry, level) => (
							<>
								<DetailDrawerHeader {...stackHeader(level)}>
									<DrawerTitle>{`${entry.kind} · ${entry.id}`}</DrawerTitle>
								</DetailDrawerHeader>
								<DrawerBody>
									{level.depth === 0 ? (
										<Button
											onClick={() =>
												setStack([...stack, { kind: "practice", id: "describe-what-and-why" }])
											}
										>
											Open practice
										</Button>
									) : (
										<Button
											onClick={() => {
												flushSync(() =>
													setStack([
														{ kind: "group", id: "other-group" },
														{ kind: "practice", id: "describe-what-and-why" },
													]),
												);
												setStack([
													{ kind: "group", id: "review-ready-work" },
													{ kind: "practice", id: "describe-what-and-why" },
												]);
											}}
										>
											Replace parent and return
										</Button>
									)}
								</DrawerBody>
							</>
						)}
					</DetailDrawerStack>
				</>
			)}
		</Stateful>
	),
	play: async () => {
		const opener = screen.getByRole("button", { name: "Open group" });
		await userEvent.click(opener);
		await expectSettledVisible(await screen.findByText("group · review-ready-work"));
		const practice = screen.getByRole("button", { name: "Open practice" });
		await userEvent.click(practice);
		await expectSettledVisible(await screen.findByText("practice · describe-what-and-why"));
		await userEvent.click(within(popupAt(1)).getByRole("button", { name: "Back" }));
		await waitFor(async () => expect(popups()).toHaveLength(1));
		await waitFor(async () => expect(practice).toHaveFocus());
		await userEvent.click(practice);
		await expectSettledVisible(await screen.findByText("practice · describe-what-and-why"));
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(popups()).toHaveLength(1));
		await waitFor(async () => expect(practice).toHaveFocus());
		await userEvent.click(practice);
		await expectSettledVisible(await screen.findByText("practice · describe-what-and-why"));
		let replaced = false;
		const observer = new MutationObserver((records) => {
			for (const record of records) {
				for (const node of record.addedNodes) {
					if (node instanceof HTMLElement && node.textContent.includes("group · other-group")) {
						replaced = true;
					}
				}
			}
		});
		observer.observe(document.body, { childList: true, subtree: true });
		try {
			await userEvent.click(screen.getByRole("button", { name: "Replace parent and return" }));
			await expectSettledVisible(await screen.findByText("practice · describe-what-and-why"));
			await expect(replaced).toBe(true);
			const parent = popupAt(0);
			await userEvent.click(within(popupAt(1)).getByRole("button", { name: "Back" }));
			await waitFor(async () => expect(popups()).toHaveLength(1));
			await waitFor(async () => expect(parent.contains(document.activeElement)).toBe(true));
			await userEvent.tab();
			await expect(parent.contains(document.activeElement)).toBe(true);
		} finally {
			observer.disconnect();
		}
		await userEvent.click(within(popupAt(0)).getByRole("button", { name: "Close" }));
		await waitFor(async () => expect(popups()).toHaveLength(0));
		await waitFor(async () => expect(opener).toHaveFocus());
	},
});

export const NarrowViewport = meta.story({
	args: {
		stack: [
			{ kind: "group", id: "review-ready-work" },
			{ kind: "practice", id: "describe-what-and-why" },
		],
	},
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectSettledVisible(await screen.findByText("practice · describe-what-and-why"));
		const frontmost = popupAt(1);
		await expect(frontmost.getBoundingClientRect().width).toBe(window.innerWidth);
	},
});

export const DarkMode = meta.story({
	args: {
		stack: [
			{ kind: "group", id: "review-ready-work" },
			{ kind: "practice", id: "describe-what-and-why" },
		],
	},
	globals: { theme: "dark" },
});
