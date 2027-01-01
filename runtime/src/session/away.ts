// A tool gives no answer now. Nothing asks it again before this time.
export class AwayError extends Error {
	override readonly name = "AwayError";
	readonly until: number;
	constructor(until: number) {
		super("A tool gives no answer now");
		this.until = until;
	}
}
// Each try waits twice as long as the one before, up to five minutes.
export const waits = (tries: number) => Math.min(1000 * 2 ** tries, 300_000);
// How long a question waits for its own words. The time starts at the first read that fails, and a read that works
// ends it.
export interface Unread {
	waited: number;
	tries: number;
	at: number;
	// When the next read comes.
	due: number;
}
const late = 300_000;
// The next read, or nothing after the whole time. A read that comes long after its time had a pause before it: no
// budget, a closed workspace or a stopped server. Nobody asked the tool then, so the pause does not count. The reads
// start again with short waits and have five minutes at least.
export function readAgain(before: Unread | undefined, now: number, limit: number) {
	const paused = before !== undefined && now - before.due > late;
	let waited = 0;
	if (before !== undefined) {
		waited = paused ? Math.min(before.waited, limit - late) : before.waited + now - before.at;
	}
	if (waited >= limit) {
		return;
	}
	const tries = before === undefined || paused ? 0 : before.tries + 1;
	return {
		waited,
		tries,
		at: now,
		due: now + Math.min(waits(tries), limit - waited),
	} satisfies Unread;
}
