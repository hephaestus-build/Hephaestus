import assert from "node:assert/strict";
import { test } from "node:test";
import { readAgain, type Unread } from "#src/mentoring/sessions/session/unread.ts";

const hour = 3_600_000;
const limit = 24 * hour;
const day = new Date("2027-01-01T08:00:00Z").getTime();
// Every read fails until the time is over. Returns when the last one was, and how many there were.
function down(first: Unread | undefined, from: number) {
	let unread = first;
	let now = from;
	for (let reads = 1; ; reads += 1) {
		const next = readAgain(unread, now, limit);
		if (next === undefined) {
			return { now, reads };
		}
		assert.ok(next.due - now <= 300_000, "the pauses stop growing at five minutes");
		unread = next;
		now = next.due;
	}
}

await test("a question waits for exactly the whole time in which its tool is down", () => {
	assert.equal(down(undefined, day).now, day + limit);
});

await test("a pause does not count, and the question gets real tries after it", () => {
	const last: Unread = { waited: limit - 1, tries: 200, at: day, due: day + 1 };
	const resumed = day + 72 * hour;
	assert.equal(readAgain(last, resumed, limit)?.due, resumed + 1000, "the waits are short again");
	assert.ok(down(last, resumed).reads > 5);
	const half = readAgain(undefined, day, limit);
	assert.ok(half);
	const { now, reads } = down(half, day + 72 * hour);
	assert.equal(now, day + 72 * hour + limit);
	assert.ok(reads > 200);
});
