import { type ReactNode, useEffect, useLayoutEffect, useRef, useState } from "react";

import { Drawer, DrawerContent } from "@/components/ui/drawer";

import { type DetailStackEntry, detailStackKey } from "./detail-stack";
import { useArrived } from "./use-arrived";

export interface DetailDrawerLevel {
	/** Return to an earlier level through the same dismissal as Back. */
	closeTo: (depth: number) => void;
	depth: number;
	/** Whether a level is covering another, which is what decides "back" against "close". */
	nested: boolean;
}

export interface DetailDrawerStackProps<TKind extends string = string> {
	/** The open levels, outermost first. */
	stack: DetailStackEntry<TKind>[];
	/**
	 * Kinds whose close goes straight to the URL, skipping the exit animation the others get.
	 *
	 * For a level holding a draft, where `useUnsavedChanges` blocks the navigation to ask about it:
	 * animating out first unmounts the form while the prompt is still on screen, and a refused
	 * navigation then leaves the level closed with the URL still holding it open.
	 */
	guardedKinds?: readonly TKind[];
	/** Called with the depth to close down to — `close(0)` dismisses the whole stack. */
	onClose: (depth: number) => void;
	/**
	 * The id of the heading that takes focus when the stack closes and the control that opened it has
	 * left the page, as when a level hides or deletes the row it opened from. It also does when no
	 * control opened the stack, as when the address did.
	 */
	removedFocusId?: string | undefined;
	children: (entry: DetailStackEntry<TKind>, level: DetailDrawerLevel) => ReactNode;
	/**
	 * What a level shows under its body, after whatever `children` draws for it: one place for a
	 * footer every level of a surface shares, so no level has to carry it.
	 */
	footer?: (entry: DetailStackEntry<TKind>) => ReactNode;
}

/**
 * Each level renders the next *inside* its own content, so a child level is a popup nested in its
 * parent's. UI SDK leaves a nested popup out of the set it makes inert when a modal one opens, which
 * is what lets a stack stay usable at every depth.
 *
 * A press on a visible layer brings that layer to the front: the page's backdrop dismisses every
 * level, the strip a covered level leaves showing dismisses everything over it, and the front
 * panel is untouched. Escape, the header control and a swipe still close one level. The layer is
 * read off the press's position, because the front level's viewport covers the whole screen and
 * is what every outside press lands on.
 *
 * Every level of every stack is the same panel, the `detail` preset: one width, so a level over
 * another covers it to the same depth and leaves the same column of it showing, whichever surface
 * and kind it is. A width a level picked for itself would move that edge, and the Practice profile,
 * Practices across the workspace and Practice reviews would each step back differently.
 *
 * A dismissal shuts the drawer first and navigates when the exit animation ends, so the URL lags it:
 * dropping the level first would render it with an entry the caller no longer has data for. Clearing
 * the close before the stack catches up re-opens the level that just left.
 */
export function DetailDrawerStack<TKind extends string>({
	stack,
	guardedKinds,
	onClose,
	removedFocusId,
	footer,
	children,
}: DetailDrawerStackProps<TKind>) {
	const [closing, setClosing] = useState<{ depth: number; key: string } | null>(null);

	// Cleared when the level that was closing leaves its depth, not on the completion frame — see the
	// JSDoc above. Held by identity, not depth alone: a level the caller swaps in at that depth mid-close
	// would otherwise mount shut and never open, and its unmounted predecessor never finishes the close.
	if (closing !== null && keyAt(stack, closing.depth) !== closing.key) {
		setClosing(null);
	}
	const closingDepth = closing?.depth ?? null;
	const setClosingDepth = (depth: number) => {
		const key = keyAt(stack, depth);
		setClosing(key === undefined ? null : { depth, key });
	};

	const opener = useOpener(stack.length > 0);

	// Mounting is the arrival `useArrived` needs; a component left mounted on `null` has already
	// spent its first render.
	if (stack.length === 0) {
		return null;
	}
	return (
		<DetailDrawerLevelView
			// The entry owns the complete level lifecycle, including initial focus and nested arrival.
			key={keyAt(stack, 0)}
			depth={0}
			finalFocus={() =>
				opener.current?.isConnected !== true && removedFocusId !== undefined
					? document.getElementById(removedFocusId)
					: opener.current
			}
			parentEntered
			stack={stack}
			guardedKinds={guardedKinds}
			closingDepth={closingDepth}
			setClosingDepth={setClosingDepth}
			onClose={onClose}
			footer={footer}
		>
			{children}
		</DetailDrawerLevelView>
	);
}

interface DetailDrawerLevelViewProps<TKind extends string> extends Omit<
	DetailDrawerStackProps<TKind>,
	"removedFocusId"
> {
	depth: number;
	/** Where focus goes when the outermost level closes; a nested level returns it to its parent. */
	finalFocus?: () => HTMLElement | null;
	parentEntered: boolean;
	closingDepth: number | null;
	setClosingDepth: (depth: number) => void;
}

/** A component, not a loop, because it owns `useArrived` and each level mounts at a different time. */
function DetailDrawerLevelView<TKind extends string>({
	depth,
	finalFocus,
	parentEntered,
	stack,
	guardedKinds,
	closingDepth,
	setClosingDepth,
	onClose,
	footer,
	children,
}: DetailDrawerLevelViewProps<TKind>) {
	const entry = stack[depth];
	const arrived = useArrived();
	// URL state can mount every level together. The parent takes native initial focus before its
	// child opens, so the child has a return target even when no control opened it.
	const [entered, setEntered] = useState(false);
	// UI SDK reports an exit complete even when its drawer unmounts mid-exit, as a level swapped out
	// while it closes does. That report must not close the level that replaced it. It arrives a
	// microtask after the drawer's ref detaches, which can be before passive cleanups run, so only a
	// layout cleanup is early enough.
	const mounted = useRef(true);
	useLayoutEffect(() => {
		mounted.current = true;
		return () => {
			mounted.current = false;
		};
	}, []);
	if (!entry) {
		return null;
	}

	const child = stack[depth + 1];
	// A jump to a breadcrumb can cross a guarded editor even when the front panel is read-only.
	function closeTo(target: number, cancel?: () => void) {
		if (guardedKinds && stack.slice(target).some(({ kind }) => guardedKinds.includes(kind))) {
			// Keep the draft mounted until the router accepts the navigation.
			cancel?.();
			onClose(target);
		} else {
			setClosingDepth(target);
		}
	}
	return (
		<Drawer
			// UI SDK shuts a parent's children anyway; this keeps the React tree in step.
			open={arrived && parentEntered && (closingDepth === null || depth < closingDepth)}
			swipeDirection="right"
			onOpenChange={(next, details) => {
				if (next) {
					return;
				}
				// UI SDK keeps a level that the URL removed while open on its parent's list of nested
				// popups, and closing the parent asks that level to close too. Nothing is left to close.
				if (!mounted.current) {
					details.cancel();
					return;
				}
				// Every way out is the same way out: Escape, a press outside, a swipe and the panel's
				// own controls all just close it. What protects a draft is the prompt
				// `useUnsavedChanges` raises on the navigation, not a gesture this refuses.
				const target = details.reason === "outside-press" ? pressedDepth(details.event) : depth;
				closeTo(target, () => details.cancel());
			}}
			onOpenChangeComplete={(next) => {
				if (next) {
					setEntered(true);
					return;
				}
				if (mounted.current && closingDepth === depth) {
					onClose(depth);
				}
			}}
		>
			<DrawerContent
				size="detail"
				finalFocus={finalFocus}
				style={{ "--levels-above": stack.length - depth - 1 }}
				data-covered={
					child !== undefined && (closingDepth === null || depth + 1 < closingDepth)
						? ""
						: undefined
				}
				data-detail-depth={depth}
			>
				{children(entry, { depth, nested: depth > 0, closeTo })}
				{footer?.(entry)}
				{child && (
					<DetailDrawerLevelView
						key={detailStackKey(child)}
						depth={depth + 1}
						parentEntered={entered}
						stack={stack}
						guardedKinds={guardedKinds}
						closingDepth={closingDepth}
						setClosingDepth={setClosingDepth}
						onClose={onClose}
						footer={footer}
					>
						{children}
					</DetailDrawerLevelView>
				)}
			</DrawerContent>
		</Drawer>
	);
}

function keyAt(stack: DetailStackEntry[], depth: number): string | undefined {
	const entry = stack[depth];
	return entry === undefined ? undefined : detailStackKey(entry);
}

/**
 * The depth to close down to for a press outside the front panel: one above the deepest covered
 * level under the pointer, or the whole stack when nothing but the page is there.
 */
function pressedDepth(event: MouseEvent | undefined): number {
	if (!event) {
		return 0;
	}
	const depths = document
		.elementsFromPoint(event.clientX, event.clientY)
		.flatMap((element) =>
			element instanceof HTMLElement && element.dataset.detailDepth !== undefined
				? [Number(element.dataset.detailDepth)]
				: [],
		);
	return depths.length > 0 ? Math.max(...depths) + 1 : 0;
}

/**
 * What opened the stack: the last element focused outside a level before the first level opened, the
 * row, link or button the reader left from. A level opened from the address finds that control
 * already blurred, so the drawer's own "element focused before opening" is the page, not the opener.
 *
 * Focus while a level is open is never the opener: a Select, menu or popover inside a level is a
 * popup of its own, nested in the level.
 */
function useOpener(open: boolean) {
	const opener = useRef<HTMLElement | null>(null);
	const isOpen = useRef(open);
	useLayoutEffect(() => {
		isOpen.current = open;
	}, [open]);
	useEffect(() => {
		const remember = ({ target }: FocusEvent) => {
			// The dialog check covers focus a level takes before the effect above has run.
			if (
				!isOpen.current &&
				target instanceof HTMLElement &&
				target.closest('[role="dialog"]') === null
			) {
				opener.current = target;
			}
		};
		document.addEventListener("focusin", remember);
		return () => document.removeEventListener("focusin", remember);
	}, []);
	return opener;
}
