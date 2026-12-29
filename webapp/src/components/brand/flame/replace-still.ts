import type { LivingFlame } from "./flame";

const REDUCED_MOTION = "(prefers-reduced-motion: reduce)";

/** Safari has no `requestIdleCallback`. */
function whenIdle(run: () => void): void {
	if ("requestIdleCallback" in window) {
		window.requestIdleCallback(run, { timeout: 1200 });
	} else {
		setTimeout(run, 250);
	}
}

interface ReplaceStillOptions {
	className: string | undefined;
	mirrored: boolean;
	/** The living flame that stands in `host` now, or `undefined` when the still picture is back. */
	onChange: (flame: LivingFlame | undefined) => void;
}

/**
 * Puts the living flame in the place of the still picture in `host`, once `host` is on the screen and
 * the page is idle. With reduced motion, and wherever the flame cannot start, the picture stays.
 * Returns a cleanup function when it can observe the figure.
 */
export function replaceStill(
	host: HTMLElement,
	{ className, mirrored, onChange }: ReplaceStillOptions,
): (() => void) | undefined {
	if (typeof IntersectionObserver === "undefined") {
		return undefined;
	}
	const reduced = window.matchMedia(REDUCED_MOTION);
	let end: (() => void) | undefined;

	const begin = () => {
		let ended = false;
		let flame: LivingFlame | undefined;
		const start = async () => {
			const { startFlame } = await import("./flame");
			const onLost = () => {
				flame = undefined;
				onChange(undefined);
			};
			const started = await startFlame(host, { className, mirrored, onLost });
			if (ended) {
				started.dispose();
				return;
			}
			flame = started;
			onChange(started);
		};
		const observer = new IntersectionObserver((entries) => {
			if (entries.some((entry) => entry.isIntersecting)) {
				observer.disconnect();
				whenIdle(() => {
					if (!ended) {
						// The still picture is already there, and it is the answer to every failure.
						start().catch(() => undefined);
					}
				});
			}
		});
		observer.observe(host);
		return () => {
			ended = true;
			observer.disconnect();
			if (flame !== undefined) {
				flame.dispose();
				onChange(undefined);
			}
		};
	};
	const follow = () => {
		end?.();
		end = reduced.matches ? undefined : begin();
	};
	follow();
	reduced.addEventListener("change", follow);
	return () => {
		reduced.removeEventListener("change", follow);
		end?.();
	};
}
