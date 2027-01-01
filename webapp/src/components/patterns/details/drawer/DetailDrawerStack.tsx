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
	 * control opened the stack, as when the address did. A control with an id that the page drew
	 * again takes focus itself.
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
 * The drawers that open over a page, one level over the next, each from the address of the page.
 *
 * **Use it** for a page whose rows open a record, and whose records link to other records, such as the practice profile.
 * **Not for** one record with a form: use `Sheet`. Not for a page of the workspace that opens over another: `DetailBoundary` does that. § Drawer or route in DESIGN.md decides between a level and a page.
 *
 * Each level is the same panel with one width, so a covered level shows the same strip of itself on each
 * page. A press on the strip returns to that level, and a press on the page closes the stack. Escape, the
 * header button and a swipe close one level. A level of a kind in `guardedKinds` asks about its draft first.
 * When the row that opened the stack has left the page, `removedFocusId` names the heading that takes focus.
 *
 * Each level renders the next inside its own content, so a child level is a popup nested in its parent's.
 * UI SDK leaves a nested popup out of the set it makes inert when a modal one opens, which lets the stack
 * stay usable at each depth. A dismissal closes the drawer first and navigates when the exit ends. The
 * page holds this component and `LevelPending`. The drawers load with the first level that opens (`level-parts.ts`).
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
	const finalFocus = () => {
		const from = opener.current;
		if (from?.isConnected === true) {
			return from;
		}
		// A list that reads again draws its rows again. The control with the opener's id is then the
		// same control of the same row.
		const drawnAgain = from === null || from.id === "" ? null : document.getElementById(from.id);
		if (drawnAgain !== null) {
			return drawnAgain;
		}
		return removedFocusId === undefined ? from : document.getElementById(removedFocusId);
	};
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
 * What opened the stack: the last element focused outside a level and outside a menu before the first
 * level opened, the row, link or button the reader left from. A level opened from the address finds that control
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
			// The dialog check covers focus a level takes before the effect above has run. An item of a
			// menu is gone when its menu closes, so the control that opened the menu stays the opener.
			if (
				!isOpen.current &&
				target instanceof HTMLElement &&
				target.closest('[role="dialog"], [role="menu"]') === null
			) {
				opener.current = target;
			}
		};
		document.addEventListener("focusin", remember);
		return () => document.removeEventListener("focusin", remember);
	}, []);
	return opener;
}
