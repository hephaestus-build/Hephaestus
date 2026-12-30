import { type ReactNode, Suspense, useEffect, useLayoutEffect, useRef } from "react";

import type { DetailStackEntry } from "./detail-stack";
import type { DetailDrawerStackViewProps } from "./level-frame";
import { useLevelParts } from "./level-parts";
import { LevelPending } from "./LevelPending";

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
 * Workspace practices and Practice reviews would each step back differently.
 *
 * A dismissal shuts the drawer first and navigates when the exit animation ends, so the URL lags it:
 * dropping the level first would render it with an entry the caller no longer has data for. Clearing
 * the close before the stack catches up re-opens the level that just left.
 *
 * The page holds this component and `LevelPending`. The drawers of the stack load with the first
 * level that opens (`level-parts.ts`), and `LevelPending` stands in their place for a load that
 * takes long.
 */
export function DetailDrawerStack<TKind extends string>({
	removedFocusId,
	...props
}: DetailDrawerStackProps<TKind>) {
	const opener = useOpener(props.stack.length > 0);

	// Mounting is the arrival `useArrived` needs; a component left mounted on `null` has already
	// spent its first render.
	if (props.stack.length === 0) {
		return null;
	}
	const finalFocus = () =>
		opener.current?.isConnected !== true && removedFocusId !== undefined
			? document.getElementById(removedFocusId)
			: opener.current;
	return (
		<Suspense fallback={<LevelPending finalFocus={finalFocus} onClose={() => props.onClose(0)} />}>
			<LoadedStack {...props} finalFocus={finalFocus} />
		</Suspense>
	);
}

function LoadedStack<TKind extends string>(props: DetailDrawerStackViewProps<TKind>) {
	const { DetailDrawerStackView } = useLevelParts();
	return <DetailDrawerStackView {...props} />;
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
