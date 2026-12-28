import { useState } from "react";

interface ReadFailure {
	pending: boolean;
	waitForRetry: () => Promise<unknown>;
}

/**
 * Keep the view and its error until the reads that Retry starts have all answered. The view holds
 * reads only: pass a save, a sync or any other action around it, so its state stays live.
 */
export function useRetryView<TView, TFailure extends ReadFailure>(
	scope: string | undefined,
	view: TView,
	failure: TFailure | undefined,
) {
	const [snapshot, setSnapshot] = useState<{
		scope: typeof scope;
		view: TView;
		failure: TFailure;
	}>();
	const held = snapshot?.scope === scope ? snapshot : undefined;
	if (snapshot !== undefined && held === undefined) {
		setSnapshot(undefined);
	}

	const shownFailure = held?.failure ?? failure;
	const pending = held !== undefined || shownFailure?.pending === true;

	return {
		view: held === undefined ? view : held.view,
		failure: shownFailure && {
			...shownFailure,
			pending,
			onRetry: () => {
				if (pending) {
					return;
				}
				const started = { scope, view, failure: shownFailure };
				setSnapshot(started);
				const finish = () => setSnapshot((current) => (current === started ? undefined : current));
				void shownFailure
					.waitForRetry()
					.catch(() => undefined)
					.then(finish);
			},
		},
	};
}
