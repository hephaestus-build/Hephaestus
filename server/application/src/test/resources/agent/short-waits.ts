import { syncBuiltinESMExports } from "node:module";
import { mock } from "node:test";
import timers from "node:timers/promises";

/**
 * Shortens every pause that the imported code takes with `setTimeout` of `node:timers/promises`, such
 * as the second between two tries to reach the gateway. The order of the pauses stays, and so does
 * the answer to an aborted one. `AbortSignal.timeout` and the other timers keep their time, so a
 * deadline has the length that the test gives it.
 */
const SHORTER = 50;
const wait = timers.setTimeout;
mock.method(
	timers,
	"setTimeout",
	async <T>(ms?: number, value?: T, options?: { signal?: AbortSignal }) =>
		wait((ms ?? 0) / SHORTER, value, options),
);
syncBuiltinESMExports();
