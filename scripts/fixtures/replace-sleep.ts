import { syncBuiltinESMExports } from "node:module";
import type { TestContext } from "node:test";
import timers from "node:timers/promises";

function install(setTimeout: unknown): void {
	Object.assign(timers, { setTimeout });
	// A module that imported the timer by name keeps the old one until this call.
	syncBuiltinESMExports();
}

/**
 * Replace the promise timer until the test ends. `sleep` receives each wait and the real timer. Only the pauses of
 * the code change: `AbortSignal.timeout` and `Date.now` keep the real clock.
 */
export function replaceSleep(
	t: TestContext,
	sleep: (ms: number, real: (ms: number) => Promise<void>) => Promise<void>,
): void {
	const { setTimeout: real } = timers;
	install(async (ms: number) => sleep(ms, async (wait) => real(wait)));
	t.after(() => {
		install(real);
	});
}
