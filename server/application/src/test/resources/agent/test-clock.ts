import { AsyncLocalStorage } from "node:async_hooks";
import { syncBuiltinESMExports } from "node:module";
import { mock } from "node:test";
import timers from "node:timers/promises";

export interface TestClock {
	/** Moves the time ahead. Every wait whose end the move reaches ends now, the earliest end first. */
	skip: (ms: number) => void;
	/** Moves the time ahead to `at` in steps of a second, and gives the process real turns between two steps. */
	runTo: (at: number) => Promise<void>;
}

/**
 * Puts the process on a clock that a test can move ahead: `Date.now`, `setTimeout` and `AbortSignal.timeout`. Time
 * also goes on by itself, so work that takes real time still counts against its limit. `setInterval` stays real: it
 * looks at `Date.now` when it fires.
 */
export function startTestClock(): TestClock {
	const realNow = Date.now.bind(Date);
	const realSetTimeout = globalThis.setTimeout;
	const realClearTimeout = globalThis.clearTimeout;
	const waits = new Map<unknown, { due: number; end: () => void; timer: NodeJS.Timeout }>();
	let ahead = 0;
	mock.method(Date, "now", () => realNow() + ahead);
	mock.method(
		globalThis,
		"setTimeout",
		(callback: (...args: unknown[]) => void, delay = 0, ...args: unknown[]) => {
			// A wait that `skip` ends early runs as its own caller, like a timer that ends by itself.
			const run = AsyncLocalStorage.bind(callback);
			const end = () => {
				waits.delete(timer);
				run(...args);
			};
			const timer = realSetTimeout(end, delay);
			waits.set(timer, { due: Date.now() + delay, end, timer });
			return timer;
		},
	);
	mock.method(globalThis, "clearTimeout", (timer?: NodeJS.Timeout) => {
		realClearTimeout(waits.get(timer)?.timer ?? timer);
		waits.delete(timer);
	});
	mock.method(
		timers,
		"setTimeout",
		async (delay?: number, value?: unknown, options?: { signal?: AbortSignal }) => {
			const signal = options?.signal;
			const elapsed = Promise.withResolvers<unknown>();
			const abort = () =>
				elapsed.reject(new DOMException("The operation was aborted", "AbortError"));
			const timer = setTimeout(() => elapsed.resolve(value), delay);
			signal?.addEventListener("abort", abort, { once: true });
			if (signal?.aborted === true) {
				abort();
			}
			try {
				return await elapsed.promise;
			} finally {
				clearTimeout(timer);
				signal?.removeEventListener("abort", abort);
			}
		},
	);
	// A module that imports the wait by name must get this one too.
	syncBuiltinESMExports();
	mock.method(AbortSignal, "timeout", (delay: number) => {
		const controller = new AbortController();
		setTimeout(
			() => controller.abort(new DOMException("The operation timed out", "TimeoutError")),
			delay,
		).unref();
		return controller.signal;
	});
	const skip = (ms: number) => {
		ahead += ms;
		for (const wait of [...waits.values()].toSorted((left, right) => left.due - right.due)) {
			const holdsProcess = wait.timer.hasRef();
			realClearTimeout(wait.timer);
			wait.timer = realSetTimeout(wait.end, Math.max(0, wait.due - Date.now()));
			if (!holdsProcess) {
				wait.timer.unref();
			}
		}
	};
	return {
		skip,
		runTo: async (at) => {
			while (Date.now() < at) {
				skip(1000);
				const turns = Promise.withResolvers<undefined>();
				realSetTimeout(() => turns.resolve(undefined), 5);
				await turns.promise;
			}
		},
	};
}
