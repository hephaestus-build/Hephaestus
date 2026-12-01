import { useLayoutEffect, useState } from "react";

/**
 * False on the first render, true from the commit onwards. UI SDK shows a popup that mounts already
 * open at rest: no `data-starting-style` frame, no enter transition, and no focus moved into it.
 * Anything mounted from the URL does so: a drawer level, a thread panel.
 *
 * A layout effect, not a frame: `requestAnimationFrame` can land after a caller has looked for the
 * panel and found nothing.
 */
export function useArrived(): boolean {
	const [arrived, setArrived] = useState(false);
	// oxlint-disable-next-line react/set-state-in-effect -- The extra render is the point: the closed frame has to be committed before the level opens, which is the only way UI SDK runs its enter transition.
	useLayoutEffect(() => setArrived(true), []);
	return arrived;
}
