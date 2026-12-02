import { type ReactNode, useEffect, useLayoutEffect, useRef, useState } from "react";

import { Drawer, DrawerContent } from "@/components/ui/drawer";

import { type DetailStackEntry, detailStackKey } from "./detail-stack";
import { useArrived } from "./use-arrived";

export interface DetailDrawerLevel {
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
	children: (entry: DetailStackEntry<TKind>, level: DetailDrawerLevel) => ReactNode;
	/**
	 * What a level shows under its body, after whatever `children` draws for it: one place for a
	 * footer every level of a surface shares, so no level has to carry it.
	 */
	footer?: (entry: DetailStackEntry<TKind>) => ReactNode;
	/**
	 * Shows the levels without letting anyone reach them, for the guided tour, which opens and closes
	 * them and draws its own controls above them: no backdrop, no focus, nothing closes them from
	 * inside, and they leave the accessibility tree, where the tour's words say what they show.
	 */
	inert?: boolean;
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
	footer,
	children,
	inert = false,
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

	// An inert stack never took focus, so it has none to give back.
	useFocusReturn(!inert && stack.length > 0);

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
			parentEntered
			stack={stack}
			guardedKinds={guardedKinds}
			closingDepth={closingDepth}
			setClosingDepth={setClosingDepth}
			onClose={onClose}
			footer={footer}
			inert={inert}
		>
			{children}
		</DetailDrawerLevelView>
	);
}

interface DetailDrawerLevelViewProps<TKind extends string> extends Omit<
	DetailDrawerStackProps<TKind>,
	"inert"
> {
	inert: boolean;
	depth: number;
	parentEntered: boolean;
	closingDepth: number | null;
	setClosingDepth: (depth: number) => void;
}

/** A component, not a loop, because it owns `useArrived` and each level mounts at a different time. */
function DetailDrawerLevelView<TKind extends string>({
	depth,
	parentEntered,
	stack,
	guardedKinds,
	closingDepth,
	setClosingDepth,
	onClose,
	footer,
	children,
	inert,
}: DetailDrawerLevelViewProps<TKind>) {
	const entry = stack[depth];
	const arrived = useArrived();
	// URL state can mount every level together. The parent takes native initial focus before its
	// child opens, so the child has a return target even when no control opened it.
	const [entered, setEntered] = useState(false);
	// UI SDK reports an exit complete even when its drawer unmounted mid-exit, as a level swapped out
	// while it closes does. That report must not close the level that replaced it.
	const mounted = useRef(true);
	useEffect(() => {
		mounted.current = true;
		return () => {
			mounted.current = false;
		};
	}, []);
	if (!entry) {
		return null;
	}

	const child = stack[depth + 1];
	const guarded = guardedKinds?.includes(entry.kind) ?? false;
	return (
		<Drawer
			// UI SDK shuts a parent's children anyway; this keeps the React tree in step.
			open={arrived && parentEntered && (closingDepth === null || depth < closingDepth)}
			modal={!inert}
			swipeDirection="right"
			onOpenChange={(next, details) => {
				// An inert stack belongs to its caller, which alone opens and closes its levels.
				if (next || inert) {
					return;
				}
				// Every way out is the same way out: Escape, a press outside, a swipe and the panel's
				// own controls all just close it. What protects a draft is the prompt
				// `useUnsavedChanges` raises on the navigation, not a gesture this refuses.
				const target = details.reason === "outside-press" ? pressedDepth(details.event) : depth;
				if (guarded) {
					// The navigation decides, and the prompt can keep the level open for as long as the
					// reader takes. So the drawer refuses its own close: the level leaves when the
					// navigation removes it from the stack.
					details.cancel();
					onClose(target);
					return;
				}
				setClosingDepth(target);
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
				dimWhenNested={false}
				covered={child !== undefined && (closingDepth === null || depth + 1 < closingDepth)}
				data-detail-depth={depth}
				inert={inert}
				initialFocus={inert ? "none" : undefined}
				finalFocus={inert ? "none" : undefined}
			>
				{children(entry, { depth, nested: depth > 0 })}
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
						inert={inert}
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
 * Gives focus back to what opened the stack once the last level has gone: the row, link or button
 * the reader left from, so a keyboard reader continues where they were. URL-controlled navigation
 * can blur that control before the popup mounts; this covers that case only when the framework
 * has not already returned focus to a connected target.
 *
 * The opener is the last element focused before the first level opened. Focus while a level is
 * open is never the opener: a Select, menu or popover inside a level is a popup of its own, nested in
 * the level. An opener the page has since removed, or a reader who
 * already moved focus elsewhere, is left alone.
 */
function useFocusReturn(open: boolean) {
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
	const wasOpen = useRef(open);
	useEffect(() => {
		const closed = wasOpen.current && !open;
		wasOpen.current = open;
		if (!closed) {
			return;
		}
		const target = opener.current;
		const active = document.activeElement;
		const unclaimed = active === null || active === document.body || !active.isConnected;
		if (target?.isConnected === true && unclaimed) {
			target.focus({ preventScroll: true });
		}
	}, [open]);
}
