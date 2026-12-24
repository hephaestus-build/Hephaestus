import { spyOn } from "storybook/test";

/**
 * Holds each timer that a story starts for exactly `delay` milliseconds, until the play calls
 * `elapse`. The play then checks the state before the wait and the state after it, and does not wait.
 * A component that waits for another time starts a real timer, so the play fails.
 */
export function holdTimers(delay: number) {
	const held = new Map<number, () => void>();
	let release: (() => void) | undefined;
	return {
		beforeEach: () => {
			held.clear();
			const browser: Window = window;
			const start = browser.setTimeout.bind(browser);
			const stop = browser.clearTimeout.bind(browser);
			// The browser numbers its timers upwards from 1, so a negative number is never one of them.
			let last = 0;
			const starts = spyOn(browser, "setTimeout").mockImplementation(
				(handler, timeout, ...args: unknown[]) => {
					if (timeout !== delay || typeof handler !== "function") {
						return start(handler, timeout, ...args);
					}
					last -= 1;
					held.set(last, () => {
						Reflect.apply(handler, window, args);
					});
					return last;
				},
			);
			const stops = spyOn(browser, "clearTimeout").mockImplementation((id) => {
				if (id === undefined || !held.delete(id)) {
					stop(id);
				}
			});
			release = () => {
				starts.mockRestore();
				stops.mockRestore();
			};
			return release;
		},
		/**
		 * Runs each held timer, as if `delay` had passed, and holds no more. `waitFor` starts timers of
		 * its own, 1000 ms by default, so call this before it.
		 */
		elapse: () => {
			release?.();
			for (const run of held.values()) {
				run();
			}
		},
	};
}
