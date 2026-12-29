import { type RefObject, useEffect, useLayoutEffect, useRef } from "react";

/**
 * What opened the stack: the last element focused outside a level before the first level opened, the
 * row, link or button the reader left from. A level opened from the address finds that control
 * already blurred, so the drawer's own "element focused before opening" is the page, not the opener.
 *
 * Focus while a level is open is never the opener: a Select, menu or popover inside a level is a
 * popup of its own, nested in the level.
 */
export function useDrawerOpener(open: boolean, captured?: RefObject<HTMLElement | null>) {
	const opener = useRef<HTMLElement | null>(null);
	const isOpen = useRef(open);
	useLayoutEffect(() => {
		isOpen.current = open;
	}, [open]);
	useEffect(() => {
		if (captured !== undefined) {
			return;
		}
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
	}, [captured]);
	return captured ?? opener;
}
