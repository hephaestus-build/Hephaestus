import type { StoryContext } from "@storybook/react-vite";
import { useState } from "react";
import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { expectNoOverflowingElement, expectTargetSize } from "@/stories/reflow";
import { nextFrame } from "@/test/async";

import {
	type SortableCatalogEntry,
	type SortableCatalogGroup,
	SortableCatalogTree,
} from "./SortableCatalogTree";

const groups: SortableCatalogGroup[] = [
	{ slug: "delivery", name: "Delivery", position: 0 },
	{ slug: "quality", name: "Quality", position: 1 },
];

const entries: SortableCatalogEntry[] = [
	{
		slug: "small-changes",
		name: "Small, reviewable changes",
		groupSlug: "delivery",
		position: 0,
	},
	{
		slug: "explain-why",
		name: "Explain what changed and why",
		groupSlug: "delivery",
		position: 1,
	},
	{
		slug: "no-stale-drafts",
		name: "Drafts are not left open",
		groupSlug: "delivery",
		position: 2,
	},
	{
		slug: "tests-with-changes",
		name: "Tests ship with the change",
		groupSlug: "quality",
		position: 0,
	},
	{ slug: "orphan", name: "Not filed anywhere yet", groupSlug: null, position: 0 },
];

interface HarnessProps {
	/** Groups whose own rows may not be reordered, while the groups stay valid destinations. */
	blockedOrderBuckets?: readonly string[];
	blockedDestinations?: readonly string[];
	/** Groups that may not change their own position, while everything inside them still moves. */
	disabledGroups?: readonly string[];
	/** Rows that may not move at all — not up, not down, and not into another group. */
	disabledEntries?: readonly string[];
	/** Rows that may move up and down inside their group, but not into another one. */
	groupLockedEntries?: readonly string[];
	/** When set, only these rows are listed — the shape a search box produces. */
	visible?: readonly string[];
	rejectPlacement?: boolean;
	/**
	 * A save that starts one task after the move, as a mutation does, and stays pending until the
	 * story ends it. The row and the groups are disabled meanwhile.
	 */
	holdSave?: boolean;
	/** A practice that stays in Unassigned because its saved group is gone. */
	withMissingGroup?: boolean;
	/** Display names for groups, by slug, in place of the defaults. */
	groupNames?: Readonly<Record<string, string>>;
	onPlaceEntry: (entrySlug: string, groupSlug: string | null, position: number) => void;
	onReorderGroups: (orderedSlugs: string[]) => void;
}

const NONE: readonly string[] = [];
const NO_NAMES: Readonly<Record<string, string>> = {};

/**
 * Applies the moves the tree asks for, so focus restoration and the badge counts are observable.
 *
 * Its menu items are `aria-disabled` and still clickable rather than natively `disabled` — the
 * a11y-preferred shape for a menu item, and what lets a story click a refused item at all.
 */

function CatalogTreeHarness({
	blockedOrderBuckets = NONE,
	blockedDestinations = NONE,
	disabledGroups = NONE,
	disabledEntries = NONE,
	groupLockedEntries = NONE,
	visible,
	rejectPlacement = false,
	holdSave = false,
	withMissingGroup = false,
	groupNames = NO_NAMES,
	onPlaceEntry,
	onReorderGroups,
}: HarnessProps) {
	const namedGroups = groups.map((group) => ({
		...group,
		name: groupNames[group.slug] ?? group.name,
	}));
	const [rows, setRows] = useState<SortableCatalogEntry[]>(
		withMissingGroup
			? [
					...entries,
					{
						slug: "gone",
						name: "Outlived its group",
						groupSlug: null,
						moveSourceGroupSlug: "removed",
						position: 1,
					},
				]
			: entries,
	);
	const [savingEntries, setSavingEntries] = useState<readonly string[]>(NONE);
	const [savingGroups, setSavingGroups] = useState(false);
	const [orderedGroups, setOrderedGroups] = useState(namedGroups);
	const [previousRows, setPreviousRows] = useState<SortableCatalogEntry[] | null>(null);
	const [placementFailed, setPlacementFailed] = useState(false);

	const startSave = (entrySlug: string | null) => {
		if (holdSave) {
			setTimeout(() => {
				if (entrySlug === null) {
					setSavingGroups(true);
				} else {
					setSavingEntries([entrySlug]);
				}
			}, 0);
		}
	};

	const place = (entrySlug: string, groupSlug: string | null, position: number) => {
		onPlaceEntry(entrySlug, groupSlug, position);
		startSave(entrySlug);
		if (rejectPlacement) {
			setPreviousRows(rows);
		}
		setRows((previous) => {
			const moved = previous.find((row) => row.slug === entrySlug);
			if (!moved) {
				return previous;
			}
			const rest = previous.filter((row) => row.slug !== entrySlug);
			const destination = rest
				.filter((row) => row.groupSlug === groupSlug)
				.sort((a, b) => a.position - b.position);
			destination.splice(position, 0, { ...moved, groupSlug });
			const renumbered = new Map(destination.map((row, index) => [row.slug, index]));
			return [...rest, moved].map((row) => {
				const order = renumbered.get(row.slug);
				return order == null ? row : { ...row, groupSlug, position: order };
			});
		});
	};

	return (
		<>
			{previousRows && (
				<Button
					onClick={() => {
						setRows(previousRows);
						setPreviousRows(null);
						setPlacementFailed(true);
						setSavingEntries(NONE);
					}}
				>
					Reject save
				</Button>
			)}
			{(savingEntries.length > 0 || savingGroups) && (
				<Button
					onClick={() => {
						setSavingEntries(NONE);
						setSavingGroups(false);
					}}
				>
					Finish save
				</Button>
			)}
			{placementFailed && <p role="alert">Could not save the practice order.</p>}
			<SortableCatalogTree
				groups={orderedGroups}
				entries={rows.map((row) =>
					groupLockedEntries.includes(row.slug) ? { ...row, groupLocked: true } : row,
				)}
				visibleEntrySlugs={visible ? new Set(visible) : undefined}
				groupReorderDisabled={savingGroups}
				disabledGroupSlugs={new Set(disabledGroups)}
				disabledEntrySlugs={new Set([...disabledEntries, ...savingEntries])}
				blockedEntryOrderBuckets={new Set(blockedOrderBuckets)}
				blockedMoveDestinationSlugs={new Set(blockedDestinations)}
				showEntryReorderHandles
				onReorderGroups={(slugs) => {
					onReorderGroups(slugs);
					startSave(null);
					setOrderedGroups(
						namedGroups.map((group) => ({ ...group, position: slugs.indexOf(group.slug) })),
					);
				}}
				onPlaceEntry={place}
				renderGroupActions={(group, move, actionTriggerRef) => (
					<Button
						variant="outline"
						size="sm"
						ref={actionTriggerRef}
						aria-disabled={!move.canMoveDown}
						aria-label={`Group down: ${group.name}`}
						onClick={move.moveDown}
					>
						Group down
					</Button>
				)}
				renderEntryContent={(entry) => <span className="min-w-0 truncate">{entry.name}</span>}
				renderEntryActions={(entry, move, actionTriggerRef) => (
					<DropdownMenu>
						<DropdownMenuTrigger
							render={
								<Button
									ref={actionTriggerRef}
									variant="ghost"
									size="sm"
									aria-label={`More actions for ${entry.name}`}
								/>
							}
						>
							Actions
						</DropdownMenuTrigger>
						{/* Outside the row: `CatalogMoveActions` says why. */}
						<DropdownMenuContent align="end" container={document.body}>
							<DropdownMenuItem aria-disabled={!move.canMoveUp} onSelect={move.moveUp}>
								Move up
							</DropdownMenuItem>
							<DropdownMenuItem aria-disabled={!move.canMoveDown} onSelect={move.moveDown}>
								Move down
							</DropdownMenuItem>
							<DropdownMenuItem
								aria-disabled={move.currentGroupSlug !== null && !move.canMoveTo(null)}
								onSelect={() => move.moveTo(null)}
							>
								Move to Unassigned
							</DropdownMenuItem>
							{namedGroups.map((group) => (
								<DropdownMenuItem
									key={group.slug}
									aria-disabled={
										move.currentGroupSlug !== group.slug && !move.canMoveTo(group.slug)
									}
									onSelect={() => move.moveTo(group.slug)}
								>
									Move to {group.name}
								</DropdownMenuItem>
							))}
						</DropdownMenuContent>
					</DropdownMenu>
				)}
				getEmptyLabel={(_groupSlug, total) =>
					total > 0 ? "No matching practices." : "Nothing filed here yet."
				}
			/>
		</>
	);
}

/** No `autodocs`: these stories render a harness, whose props would be published as the API. */
const meta = preview.meta({
	component: CatalogTreeHarness,
	parameters: { layout: "padded" },
	args: { onPlaceEntry: fn(), onReorderGroups: fn() },
});

const openActions = async (canvas: StoryContext<HarnessProps>["canvas"], name: string) => {
	// A menu left over from a previous step outlives the click that dismissed it by a frame, and
	// `findByRole("menu")` would hand back that one.
	await waitFor(async () => expect(screen.queryByRole("menu")).toBeNull());
	await userEvent.click(canvas.getByRole("button", { name: `More actions for ${name}` }));
	return within(await screen.findByRole("menu"));
};

const announcement = () =>
	document.querySelector('[data-ui-sdk-announcer][aria-live="assertive"]')?.textContent.trim() ??
	"";

const rowOf = (canvas: StoryContext<HarnessProps>["canvas"], name: string) => {
	const row = canvas.getByRole("button", { name: `Reorder ${name}` }).closest('[role="listitem"]');
	if (!(row instanceof HTMLElement)) {
		throw new Error(`No row for ${name}`);
	}
	return row;
};

const dragTo = async (handle: HTMLElement, clientY: number, pointerType = "mouse") => {
	const box = handle.getBoundingClientRect();
	const clientX = Math.round(box.left + box.width / 2);
	const startY = Math.round(box.top + box.height / 2);
	const send = (type: string, y: number, target: EventTarget = document) =>
		target.dispatchEvent(
			new PointerEvent(type, {
				bubbles: true,
				cancelable: true,
				button: 0,
				buttons: type === "pointerup" ? 0 : 1,
				pointerType,
				isPrimary: true,
				pointerId: 1,
				clientX,
				clientY: y,
			}),
		);

	send("pointerdown", startY, handle);
	send("pointermove", startY + (clientY < startY ? -12 : 12));
	await waitFor(async () => expect(announcement()).toMatch(/^(?:Picked up|Moving)/u));
	send("pointermove", clientY);
	send("pointerup", clientY);
	await waitFor(async () => expect(announcement()).toMatch(/^(?:Moved|Move canceled)/u));
};

export const Default = meta.story();

/**
 * A move unmounts the row from one bucket and mounts it in the other, so the menu's own focus
 * restoration has nothing to return to and focus falls to the document — dropping a keyboard reader
 * at the top of the page after every move (WCAG 2.2 SC 2.4.3 Focus Order).
 */
export const MovingBetweenGroupsKeepsFocusOnTheRow = meta.story({
	play: async ({ args, canvas }) => {
		const quality = canvas.getByRole("button", { name: /^Quality/u });
		await userEvent.click(quality);
		await expect(quality).toHaveAttribute("aria-expanded", "false");
		const menu = await openActions(canvas, "Small, reviewable changes");

		await userEvent.click(menu.getByRole("menuitem", { name: "Move to Quality" }));

		await expect(args.onPlaceEntry).toHaveBeenCalledWith("small-changes", "quality", 1);
		await expect(quality).toHaveAttribute("aria-expanded", "true");
		await expect(
			await canvas.findByRole("button", { name: "More actions for Small, reviewable changes" }),
		).toHaveFocus();
	},
});

export const AGroupWithAMoveInFlightIsNotADestination = meta.story({
	args: { blockedDestinations: ["quality"] },
	play: async ({ args, canvas }) => {
		const menu = await openActions(canvas, "Explain what changed and why");
		const blocked = menu.getByRole("menuitem", { name: "Move to Quality" });

		await expect(blocked).toHaveAttribute("aria-disabled", "true");
		// One blocked group, not a row that has stopped moving.
		await expect(menu.getByRole("menuitem", { name: "Move to Unassigned" })).toHaveAttribute(
			"aria-disabled",
			"false",
		);
		// Blocking a destination says nothing about ordering inside the row's own group.
		await expect(menu.getByRole("menuitem", { name: "Move up" })).toHaveAttribute(
			"aria-disabled",
			"false",
		);

		await userEvent.click(blocked);
		await expect(args.onPlaceEntry).not.toHaveBeenCalled();
	},
});

export const AGroupWithAReorderInFlightStillAcceptsArrivals = meta.story({
	args: { blockedOrderBuckets: ["delivery"] },
	play: async ({ args, canvas }) => {
		const menu = await openActions(canvas, "Explain what changed and why");

		await expect(menu.getByRole("menuitem", { name: "Move up" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(menu.getByRole("menuitem", { name: "Move down" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(menu.getByRole("menuitem", { name: "Move to Quality" })).toHaveAttribute(
			"aria-disabled",
			"false",
		);

		await userEvent.click(menu.getByRole("menuitem", { name: "Move up" }));
		await expect(args.onPlaceEntry).not.toHaveBeenCalled();
	},
});

/** The move itself refuses too, because the caller renders the control and may leave it reachable. */
export const TheEndsOfAGroupHaveNowhereToGo = meta.story({
	play: async ({ args, canvas }) => {
		const first = await openActions(canvas, "Small, reviewable changes");
		const up = first.getByRole("menuitem", { name: "Move up" });
		await expect(up).toHaveAttribute("aria-disabled", "true");
		await userEvent.click(up);
		await expect(args.onPlaceEntry).not.toHaveBeenCalled();

		const last = await openActions(canvas, "Drafts are not left open");
		const down = last.getByRole("menuitem", { name: "Move down" });
		await expect(down).toHaveAttribute("aria-disabled", "true");
		await userEvent.click(down);
		await expect(args.onPlaceEntry).not.toHaveBeenCalled();
	},
});

export const ReorderingInsideAGroup = meta.story({
	play: async ({ args, canvas }) => {
		const menu = await openActions(canvas, "Explain what changed and why");

		await userEvent.click(menu.getByRole("menuitem", { name: "Move down" }));

		await expect(args.onPlaceEntry).toHaveBeenCalledWith("explain-why", "delivery", 2);
	},
});

export const AGroupWithItsOwnMoveInFlightHoldsItsPosition = meta.story({
	args: { disabledGroups: ["delivery"] },
	play: async ({ args, canvas }) => {
		await expect(canvas.getByRole("button", { name: "Group down: Delivery" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getByRole("button", { name: "Reorder Delivery" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		// Quality's own grip, not its "Group down": it is the last group, so down is refused by the
		// ends-of-list arithmetic whatever this prop does, and asserting that would prove nothing.
		await expect(canvas.getByRole("button", { name: "Reorder Quality" })).not.toHaveAttribute(
			"aria-disabled",
			"true",
		);

		const menu = await openActions(canvas, "Explain what changed and why");
		await userEvent.click(menu.getByRole("menuitem", { name: "Move down" }));
		await expect(args.onPlaceEntry).toHaveBeenCalledWith("explain-why", "delivery", 2);
	},
});

export const ARowWithItsOwnMoveInFlightCannotLeaveEither = meta.story({
	args: { disabledEntries: ["explain-why"] },
	play: async ({ args, canvas }) => {
		const pinned = await openActions(canvas, "Explain what changed and why");

		for (const name of ["Move up", "Move down", "Move to Quality", "Move to Unassigned"]) {
			await expect(pinned.getByRole("menuitem", { name })).toHaveAttribute("aria-disabled", "true");
		}
		await userEvent.click(pinned.getByRole("menuitem", { name: "Move to Quality" }));
		await expect(args.onPlaceEntry).not.toHaveBeenCalled();

		await expect(
			canvas.getByRole("button", { name: "Reorder Explain what changed and why" }),
		).toHaveAttribute("aria-disabled", "true");

		// A guard applied to the bucket rather than to the slug would look identical on the pinned row.
		const sibling = await openActions(canvas, "Drafts are not left open");
		await expect(sibling.getByRole("menuitem", { name: "Move to Quality" })).toHaveAttribute(
			"aria-disabled",
			"false",
		);
	},
});

/** A row whose group is fixed elsewhere, such as a practice edited in the practice repository. */
export const ARowWithAFixedGroupStillReorders = meta.story({
	args: { groupLockedEntries: ["explain-why"] },
	play: async ({ args, canvas }) => {
		const locked = await openActions(canvas, "Explain what changed and why");

		for (const name of ["Move to Quality", "Move to Unassigned"]) {
			await expect(locked.getByRole("menuitem", { name })).toHaveAttribute("aria-disabled", "true");
		}
		await userEvent.click(locked.getByRole("menuitem", { name: "Move to Quality" }));
		await expect(args.onPlaceEntry).not.toHaveBeenCalled();
		// Its position is still the workspace's to change.
		await expect(
			canvas.getByRole("button", { name: "Reorder Explain what changed and why" }),
		).toBeEnabled();

		const again = await openActions(canvas, "Explain what changed and why");
		await userEvent.click(again.getByRole("menuitem", { name: "Move down" }));
		await expect(args.onPlaceEntry).toHaveBeenCalledTimes(1);
		await expect(args.onPlaceEntry).toHaveBeenCalledWith("explain-why", "delivery", 2);
	},
});

export const FilteringHidesRowsWithoutShrinkingTheCounts = meta.story({
	args: { visible: ["explain-why", "tests-with-changes"] },
	play: async ({ canvas }) => {
		const delivery = canvas.getByRole("button", { name: /^Delivery/u });
		await expect(delivery).toHaveTextContent("3");
		await expect(canvas.getByText("Explain what changed and why")).toBeVisible();
		await expect(canvas.queryByText("Small, reviewable changes")).toBeNull();

		// Unassigned is a bucket rather than a group, and counts the same way.
		await expect(canvas.getByText("Unassigned").parentElement).toHaveTextContent("1");
		await expect(canvas.getByText("No matching practices.")).toBeVisible();
	},
});

/** Every drop that reaches the server costs a round trip and a re-render of the whole catalog. */
export const DroppingARowWhereItAlreadyIsIsNotAMove = meta.story({
	play: async ({ args, canvas }) => {
		const next = rowOf(canvas, "Explain what changed and why").getBoundingClientRect();

		// Onto the next row but short of its midpoint, which resolves to "before it" — the position
		// the dragged row is already in.
		await dragTo(
			canvas.getByRole("button", { name: "Reorder Small, reviewable changes" }),
			Math.round(next.top + 2),
		);

		// The drop resolved a destination, so this is the guard refusing a no-op rather than a drag
		// that never found anywhere to land and would refuse everything.
		await expect(announcement()).toBe(
			"Moved Small, reviewable changes to position 1 of 3 in Delivery.",
		);
		await expect(args.onPlaceEntry).not.toHaveBeenCalled();
	},
});

export const DraggingARowPastTheNextRowsMidpoint = meta.story({
	play: async ({ args, canvas }) => {
		const next = rowOf(canvas, "Explain what changed and why").getBoundingClientRect();

		await dragTo(
			canvas.getByRole("button", { name: "Reorder Small, reviewable changes" }),
			Math.round(next.bottom - 2),
		);

		await expect(args.onPlaceEntry).toHaveBeenCalledWith("small-changes", "delivery", 1);
	},
});

export const TouchMovesAPracticeBetweenGroups = meta.story({
	play: async ({ args, canvas }) => {
		const destination = rowOf(canvas, "Tests ship with the change").getBoundingClientRect();

		await dragTo(
			canvas.getByRole("button", { name: firstPracticeHandle }),
			Math.round(destination.top + 2),
			"touch",
		);

		await expect(args.onPlaceEntry).toHaveBeenCalledTimes(1);
		await expect(args.onPlaceEntry).toHaveBeenCalledWith("small-changes", "quality", 0);
	},
});

export const PickingUpAgainStartsFromTheNewPosition = meta.story({
	play: async ({ args, canvas, userEvent: user }) => {
		const handle = canvas.getByRole("button", { name: firstPracticeHandle });
		const neighbor = rowOf(canvas, "Explain what changed and why");
		await dragTo(handle, Math.round(neighbor.getBoundingClientRect().bottom - 2));
		const row = rowOf(canvas, firstPractice);
		const placed = row.getBoundingClientRect().top;
		const grip = handle.getBoundingClientRect();
		const x = grip.left + grip.width / 2;
		const y = grip.top + grip.height / 2;

		await user.pointer([
			{ target: handle, coords: { x, y }, keys: "[MouseLeft>]" },
			{ target: handle, coords: { x, y: y - 5 } },
		]);
		await expect(row).toHaveAttribute("data-dragging");
		await expect(row.getBoundingClientRect().top).toBe(placed);

		await user.pointer({
			target: neighbor,
			coords: { x, y: neighbor.getBoundingClientRect().top + 2 },
		});
		await waitFor(async () => expect(row.getBoundingClientRect().top).toBeLessThan(placed));
		await user.keyboard("[Escape]");
		await expect(row.getBoundingClientRect().top).toBe(placed);
		await expect(row).not.toHaveAttribute("data-moving");
		await user.pointer({ target: handle, keys: "[/MouseLeft]" });
		await expect(args.onPlaceEntry).toHaveBeenCalledTimes(1);
	},
});

export const KeyboardStepDownPassesTheNextRow = meta.story({
	play: async ({ args, canvas }) => {
		const name = "Explain what changed and why";
		canvas.getByRole("button", { name: `Reorder ${name}` }).focus();
		await userEvent.keyboard("[Space]");
		await waitFor(async () => expect(announcement()).toBe(`Picked up ${name}.`));
		await userEvent.keyboard("[ArrowDown]");
		await waitFor(async () =>
			expect(announcement()).toBe(`Moving ${name}, position 3 of 3 in Delivery.`),
		);
		await userEvent.keyboard("[Space]");
		await waitFor(async () =>
			expect(announcement()).toBe(`Moved ${name} to position 3 of 3 in Delivery.`),
		);
		await expect(args.onPlaceEntry).toHaveBeenCalledWith("explain-why", "delivery", 2);
	},
});

export const KeyboardStepUpPassesThePreviousRow = meta.story({
	play: async ({ args, canvas }) => {
		const name = "Explain what changed and why";
		canvas.getByRole("button", { name: `Reorder ${name}` }).focus();
		await userEvent.keyboard("[Space]");
		await waitFor(async () => expect(announcement()).toBe(`Picked up ${name}.`));
		await userEvent.keyboard("[ArrowUp]");
		await waitFor(async () =>
			expect(announcement()).toBe(`Moving ${name}, position 1 of 3 in Delivery.`),
		);
		await userEvent.keyboard("[Space]");
		await waitFor(async () =>
			expect(announcement()).toBe(`Moved ${name} to position 1 of 3 in Delivery.`),
		);
		await expect(args.onPlaceEntry).toHaveBeenCalledWith("explain-why", "delivery", 0);
	},
});

export const KeyboardReordersGroups = meta.story({
	play: async ({ args, canvas }) => {
		const handle = canvas.getByRole("button", { name: "Reorder Delivery" });
		handle.focus();
		await userEvent.keyboard("[Space]");
		await waitFor(async () => expect(announcement()).toBe("Picked up Delivery group."));
		await userEvent.keyboard("[ArrowDown]");
		await waitFor(async () =>
			expect(announcement()).toBe("Moving Delivery group, position 2 of 2."),
		);
		await expect(args.onReorderGroups).not.toHaveBeenCalled();
		await waitFor(async () => expect(handle).toHaveFocus());
		await userEvent.keyboard("[Space]");
		await expect(args.onReorderGroups).toHaveBeenCalledTimes(1);
		await expect(args.onReorderGroups).toHaveBeenCalledWith(["quality", "delivery"]);
	},
});

const groupPanel = (canvas: StoryContext<HarnessProps>["canvas"], name: string) => {
	const trigger = canvas.getByRole("button", { name: new RegExp(`^${name}`, "u") });
	const panel = document.getElementById(trigger.getAttribute("aria-controls") ?? "");
	if (!panel) {
		throw new Error(`No panel for ${name}`);
	}
	return within(panel);
};

const firstPractice = "Small, reviewable changes";
const firstPracticeHandle = `Reorder ${firstPractice}`;

export const KeyboardMovesAPracticeBetweenGroups = meta.story({
	play: async ({ args, canvas }) => {
		const quality = canvas.getByRole("button", { name: /^Quality/u });
		await userEvent.click(quality);
		await expect(quality).toHaveAttribute("aria-expanded", "false");
		canvas.getByRole("button", { name: firstPracticeHandle }).focus();

		await userEvent.keyboard("[Space][ArrowRight]");
		await waitFor(async () =>
			expect(announcement()).toBe(`Moving ${firstPractice}, position 1 of 2 in Quality.`),
		);
		const handle = groupPanel(canvas, "Quality").getByRole("button", { name: firstPracticeHandle });
		const panel = handle.closest('[data-slot="accordion-panel"]');
		if (!panel) {
			throw new Error("Quality panel did not open for the keyboard move");
		}
		await expect(getComputedStyle(panel).animationName).toBe("none");
		await waitFor(async () => expect(handle).toHaveFocus());
		await expect(args.onPlaceEntry).not.toHaveBeenCalled();
		await userEvent.keyboard("[ArrowDown][Space]");

		await expect(args.onPlaceEntry).toHaveBeenCalledTimes(1);
		await expect(args.onPlaceEntry).toHaveBeenCalledWith("small-changes", "quality", 1);
		await waitFor(async () =>
			expect(announcement()).toBe(`Moved ${firstPractice} to position 2 of 2 in Quality.`),
		);
	},
});

export const EscapeCancelsTheDraft = meta.story({
	play: async ({ args, canvas }) => {
		const quality = canvas.getByRole("button", { name: /^Quality/u });
		await userEvent.click(quality);
		canvas.getByRole("button", { name: firstPracticeHandle }).focus();
		await userEvent.keyboard("[Space][ArrowRight]");
		const draftHandle = groupPanel(canvas, "Quality").getByRole("button", {
			name: firstPracticeHandle,
		});
		await waitFor(async () => expect(draftHandle).toHaveFocus());

		await userEvent.keyboard("[Escape]");

		await expect(quality).toHaveAttribute("aria-expanded", "false");
		await expect(
			groupPanel(canvas, "Delivery").getByRole("button", { name: firstPracticeHandle }),
		).toBeVisible();
		await waitFor(async () => expect(announcement()).toBe("Move canceled."));
		await expect(args.onPlaceEntry).not.toHaveBeenCalled();
		await waitFor(async () =>
			expect(
				groupPanel(canvas, "Delivery").getByRole("button", { name: firstPracticeHandle }),
			).toHaveFocus(),
		);
	},
});

export const ActionsRemainPressableBesideTheHandle = meta.story({
	play: async ({ args, canvas }) => {
		const handle = canvas.getByRole("button", { name: firstPracticeHandle });
		await expectTargetSize(handle);
		await expectTargetSize(canvas.getByRole("button", { name: "Reorder Delivery" }));
		await expect(getComputedStyle(handle).touchAction).toBe("none");
		await expect(getComputedStyle(rowOf(canvas, firstPractice)).touchAction).toBe("auto");
		const menu = await openActions(canvas, firstPractice);

		await expect(menu.getByRole("menuitem", { name: "Move to Quality" })).toBeVisible();
		await expect(rowOf(canvas, firstPractice)).not.toHaveAttribute("data-moving");
		await expect(args.onPlaceEntry).not.toHaveBeenCalled();
	},
});

export const FailedPersistenceRestoresTheSavedOrder = meta.story({
	args: { rejectPlacement: true },
	play: async ({ args, canvas }) => {
		canvas.getByRole("button", { name: firstPracticeHandle }).focus();
		await userEvent.keyboard("[Space][ArrowRight]");
		await waitFor(async () =>
			expect(
				groupPanel(canvas, "Quality").getByRole("button", { name: firstPracticeHandle }),
			).toHaveFocus(),
		);
		await userEvent.keyboard("[Space]");
		await expect(args.onPlaceEntry).toHaveBeenCalledTimes(1);
		await expect(args.onPlaceEntry).toHaveBeenCalledWith("small-changes", "quality", 0);
		await expect(
			groupPanel(canvas, "Quality").getByRole("button", { name: firstPracticeHandle }),
		).toBeVisible();

		await userEvent.click(canvas.getByRole("button", { name: "Reject save" }));

		await expect(canvas.getByRole("alert")).toHaveTextContent("Could not save the practice order.");
		await expect(
			groupPanel(canvas, "Quality").queryByRole("button", { name: firstPracticeHandle }),
		).toBeNull();
		await expect(
			groupPanel(canvas, "Delivery").getByRole("button", { name: firstPracticeHandle }),
		).toBeVisible();
		await expect(rowOf(canvas, firstPractice)).not.toHaveAttribute("data-moving");
	},
});

const focusIsInMenu = () => screen.getByRole("menu").contains(document.activeElement);

const frames = async () => {
	await nextFrame();
	await nextFrame();
};

/**
 * A save disables the grip that started it. A native `disabled` blurs a focused button, and Chromium
 * does not give the focus back when the button is enabled again, so the next Tab would start at the
 * top of the page (WCAG 2.2 SC 2.4.3 Focus Order).
 */
export const KeyboardDropKeepsFocusOnThePracticeGripWhileTheSaveRuns = meta.story({
	args: { holdSave: true },
	play: async ({ args, canvas }) => {
		const grip = () =>
			groupPanel(canvas, "Quality").getByRole("button", { name: firstPracticeHandle });
		canvas.getByRole("button", { name: firstPracticeHandle }).focus();

		await userEvent.keyboard("[Space][ArrowRight][Space]");

		await expect(args.onPlaceEntry).toHaveBeenCalledWith("small-changes", "quality", 0);
		await waitFor(async () => expect(grip()).toHaveAttribute("aria-disabled", "true"));
		await frames();
		await expect(grip()).toHaveFocus();
		canvas.getByRole("button", { name: "Finish save" }).click();
		await waitFor(async () => expect(grip()).not.toHaveAttribute("aria-disabled", "true"));
		await frames();
		await expect(grip()).toHaveFocus();
	},
});

export const KeyboardDropKeepsFocusOnTheGroupGripWhileTheSaveRuns = meta.story({
	args: { holdSave: true },
	play: async ({ args, canvas }) => {
		const grip = () => canvas.getByRole("button", { name: "Reorder Delivery" });
		grip().focus();

		await userEvent.keyboard("[Space][ArrowDown][Space]");

		await expect(args.onReorderGroups).toHaveBeenCalledWith(["quality", "delivery"]);
		await waitFor(async () => expect(grip()).toHaveAttribute("aria-disabled", "true"));
		await frames();
		await expect(grip()).toHaveFocus();
		canvas.getByRole("button", { name: "Finish save" }).click();
		await waitFor(async () => expect(grip()).not.toHaveAttribute("aria-disabled", "true"));
		await frames();
		await expect(grip()).toHaveFocus();
	},
});

/** The row returns to its saved group, which remounts it. The grip that started the move takes focus. */
export const ARefusedKeyboardMoveReturnsFocusToTheGrip = meta.story({
	args: { holdSave: true, rejectPlacement: true },
	play: async ({ canvas }) => {
		canvas.getByRole("button", { name: firstPracticeHandle }).focus();
		await userEvent.keyboard("[Space][ArrowRight][Space]");
		await waitFor(async () =>
			expect(
				groupPanel(canvas, "Quality").getByRole("button", { name: firstPracticeHandle }),
			).toHaveAttribute("aria-disabled", "true"),
		);
		await frames();

		// A script click leaves focus where it is, as the response to a request does.
		canvas.getByRole("button", { name: "Reject save" }).click();

		await expect(await canvas.findByRole("alert")).toHaveTextContent(
			"Could not save the practice order.",
		);
		await waitFor(async () =>
			expect(
				groupPanel(canvas, "Delivery").getByRole("button", { name: firstPracticeHandle }),
			).toHaveFocus(),
		);
	},
});

/** A long save must not pull focus back from a control that the reader moved to meanwhile. */
export const ARefusedMoveLeavesFocusWhereTheReaderMovedIt = meta.story({
	args: { holdSave: true, rejectPlacement: true },
	play: async ({ canvas }) => {
		canvas.getByRole("button", { name: firstPracticeHandle }).focus();
		await userEvent.keyboard("[Space][ArrowRight][Space]");
		await waitFor(async () =>
			expect(
				groupPanel(canvas, "Quality").getByRole("button", { name: firstPracticeHandle }),
			).toHaveAttribute("aria-disabled", "true"),
		);
		const elsewhere = canvas.getByRole("button", { name: "Reorder Quality" });
		elsewhere.focus();

		canvas.getByRole("button", { name: "Reject save" }).click();

		await expect(await canvas.findByRole("alert")).toBeVisible();
		await frames();
		await expect(elsewhere).toHaveFocus();
	},
});

export const ARefusedMenuMoveReturnsFocusToTheRowsActions = meta.story({
	args: { holdSave: true, rejectPlacement: true },
	play: async ({ canvas }) => {
		const actions = (group: string) =>
			groupPanel(canvas, group).getByRole("button", { name: `More actions for ${firstPractice}` });
		const menu = await openActions(canvas, firstPractice);

		await userEvent.click(menu.getByRole("menuitem", { name: "Move to Quality" }));

		await waitFor(async () => expect(actions("Quality")).toHaveFocus());
		await frames();
		await expect(actions("Quality")).toHaveFocus();
		canvas.getByRole("button", { name: "Reject save" }).click();

		await waitFor(async () => expect(actions("Delivery")).toHaveFocus());
	},
});

/**
 * A reader who moved on while the save ran is not pulled back later. The save ending is the end of
 * the move, so a re-render with focus lost, as after a pointer drag in Safari, leaves the old grip
 * alone.
 */
export const AFinishedSaveDoesNotPullFocusBackToTheOldGripLater = meta.story({
	args: { holdSave: true },
	play: async ({ canvas }) => {
		const grip = () =>
			groupPanel(canvas, "Quality").getByRole("button", { name: firstPracticeHandle });
		canvas.getByRole("button", { name: firstPracticeHandle }).focus();
		await userEvent.keyboard("[Space][ArrowRight][Space]");
		await waitFor(async () => expect(grip()).toHaveAttribute("aria-disabled", "true"));
		const elsewhere = canvas.getByRole("button", { name: "Reorder Delivery" });
		elsewhere.focus();

		canvas.getByRole("button", { name: "Finish save" }).click();

		await waitFor(async () => expect(grip()).not.toHaveAttribute("aria-disabled", "true"));
		await frames();
		await expect(elsewhere).toHaveFocus();
		// A pointer drag re-renders the tree, and it leaves focus on the document.
		elsewhere.blur();
		const neighbor = rowOf(canvas, "Explain what changed and why").getBoundingClientRect();
		await dragTo(
			canvas.getByRole("button", { name: "Reorder Drafts are not left open" }),
			Math.round(neighbor.top + 2),
		);
		await frames();

		await expect(grip()).not.toHaveFocus();
	},
});

/** Focus in another row's open menu belongs to the reader, also when a save ends meanwhile. */
export const AFinishedSaveLeavesAnotherRowsOpenMenuAlone = meta.story({
	args: { holdSave: true },
	play: async ({ canvas }) => {
		const grip = () =>
			groupPanel(canvas, "Quality").getByRole("button", { name: firstPracticeHandle });
		canvas.getByRole("button", { name: firstPracticeHandle }).focus();
		await userEvent.keyboard("[Space][ArrowRight][Space]");
		await waitFor(async () => expect(grip()).toHaveAttribute("aria-disabled", "true"));
		await openActions(canvas, "Explain what changed and why");
		await waitFor(async () => expect(focusIsInMenu()).toBe(true));

		canvas.getByRole("button", { name: "Finish save" }).click();

		await waitFor(async () => expect(grip()).not.toHaveAttribute("aria-disabled", "true"));
		await frames();
		await expect(grip()).not.toHaveFocus();
		await expect(focusIsInMenu()).toBe(true);
	},
});

export const MovingToUnassignedCountsPracticesWhoseGroupIsGone = meta.story({
	args: { withMissingGroup: true },
	play: async ({ canvas }) => {
		const unassigned = canvas.getByText("Unassigned").parentElement;
		await expect(unassigned).toHaveTextContent("2");
		const menu = await openActions(canvas, firstPractice);

		await userEvent.click(menu.getByRole("menuitem", { name: "Move to Unassigned" }));

		await waitFor(async () =>
			expect(announcement()).toBe(`Moved ${firstPractice} to position 2 of 3 in Unassigned.`),
		);
		await expect(unassigned).toHaveTextContent("3");
	},
});

/** The announcement counts the list that the row lands in, not whichever list shares the name. */
export const AGroupNamedUnassignedCountsOnlyItsOwnRows = meta.story({
	args: { withMissingGroup: true, groupNames: { quality: "Unassigned" } },
	play: async ({ canvas }) => {
		const menu = await openActions(canvas, firstPractice);

		// The real Unassigned list comes first, then the groups in their order.
		const group = menu.getAllByRole("menuitem", { name: "Move to Unassigned" }).at(1);
		if (group === undefined) {
			throw new Error("No menu item for the group");
		}
		await userEvent.click(group);

		await waitFor(async () =>
			expect(announcement()).toBe(`Moved ${firstPractice} to position 2 of 2 in Unassigned.`),
		);
	},
});

export const NarrowViewport = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvasElement }) => {
		await expectNoOverflowingElement(canvasElement);
	},
});
