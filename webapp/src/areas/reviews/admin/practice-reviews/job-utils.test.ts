import { describe, expect, it } from "vitest";

import { firstStartedAt } from "./job-utils";

const NOW = new Date("2026-05-20T12:00:00Z").getTime();
const at = (seconds: number) => new Date(NOW + seconds * 1000);

describe("firstStartedAt", () => {
	it("keeps the earliest start while every job is on its first attempt", () => {
		expect(
			firstStartedAt([
				{ attempt: 0, startedAt: at(70) },
				{ attempt: 0, startedAt: at(40) },
				{ attempt: 0, startedAt: null },
			]),
		).toStrictEqual(at(40));
	});

	// Attempt 1 is already the second attempt, and its job no longer holds the first one's start.
	it("knows no first start once a job continued, even beside an older start", () => {
		expect(firstStartedAt([{ attempt: 1, startedAt: at(894) }])).toBeUndefined();
		expect(
			firstStartedAt([
				{ attempt: 0, startedAt: at(40) },
				{ attempt: 1, startedAt: at(894) },
			]),
		).toBeUndefined();
	});

	it("knows no start where no job has started or none is kept", () => {
		expect(firstStartedAt([{ attempt: 0, startedAt: null }])).toBeUndefined();
		expect(firstStartedAt([])).toBeUndefined();
	});
});
