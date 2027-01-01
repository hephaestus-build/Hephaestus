import { z } from "zod";

import { waits } from "./away.ts";

// The tool of a question gives no answer for its words. Nothing else counts as time without the tool.
export class UnreadError extends Error {
	override readonly name = "UnreadError";
}
// How long a question waits for its own words. The time starts at the first read that fails, and a read that works
// ends it.
export const unreadShape = z.object({
	waited: z.number(),
	tries: z.number(),
	at: z.number(),
	// When the next read comes.
	due: z.number(),
});
export type Unread = z.infer<typeof unreadShape>;
const late = 300_000;
// The next read, or nothing after the whole time. A read that comes long after its time had a pause before it: no
// budget, a closed workspace, or a server that was down. Nobody asked the tool then, so the pause does not count. The reads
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
