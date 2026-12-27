import { useLayoutEffect, useRef, useState } from "react";

/**
 * `arrived` is false on the first render and true after commit. UI SDK shows a popup that mounts already
 * open at rest: no `data-starting-style` frame, no enter transition, and no focus moved into it.
 * Anything mounted from the URL does so: a drawer level, a thread panel.
 *
 * A layout effect, not a frame: `requestAnimationFrame` can land after a caller has looked for the
 * panel and found nothing.
 */
export function useArrived() {
	const [arrived, setArrived] = useState(false);
	const mounted = useRef(true);
	useLayoutEffect(() => {
		mounted.current = true;
		// oxlint-disable-next-line react/set-state-in-effect -- UI SDK needs a committed closed frame before it runs the enter transition.
		setArrived(true);
		// UI SDK reports a completed exit even when the drawer unmounts mid-exit. The report
		// can arrive before passive cleanup and must not close the replacement drawer.
		return () => {
			mounted.current = false;
		};
	}, []);
	return { arrived, mounted };
}
