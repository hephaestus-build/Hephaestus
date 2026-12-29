import { expect, it } from "vitest";
import { reviewCall } from "@/areas/reviews/admin/practice-reviews/review-call-fixtures";
import { minutesBefore, secondsAfter } from "@/stories/story-clock";
import { timelineData, branchView } from "./review-timeline";

const createdAt = minutesBefore(3);
const time = (s: number) => secondsAfter(createdAt, s);
const clocks = { createdAt, firstStartedAt: time(5), completedAt: time(80) };
const calls = [
	reviewCall("review", {
		kind: "WORKFLOW",
		label: "review",
		askedAt: time(7),
		startedAt: time(8),
		endedAt: time(60),
	}),
	reviewCall("slow", {
		parentId: "review",
		phase: "Check",
		askedAt: time(9),
		startedAt: time(10),
		endedAt: time(55),
	}),
	reviewCall("late", {
		parentId: "review",
		phase: "Check",
		askedAt: time(9),
		startedAt: time(40),
		endedAt: time(50),
	}),
];
it("measures concurrent calls from the request and separates waiting from work", () => {
	const data = timelineData(
		calls,
		[
			{
				name: "review",
				meta: { name: "Check the change", phases: [], models: [] },
				practiceSlugs: [],
			},
		],
		clocks,
		time(120).getTime(),
	);
	expect(data.end).toBe(80_000);
	expect(data.queue).toBe(5000);
	expect(data.slowest?.id).toBe("slow");
	expect(data.longestWait?.id).toBe("late");
	expect(data.longestWaitMs).toBe(31_000);
	expect(data.roots[0]).toMatchObject({
		label: "Check the change · Waited 1 s",
		start: 8000,
		duration: 52_000,
	});
	expect(data.roots[0]?.children?.[0]).toMatchObject({
		label: "Check",
		start: 10_000,
		duration: 45_000,
	});
});
it("opens only the path to a matching step without changing the clock or its siblings", () => {
	const { roots } = timelineData(calls, [], clocks, time(120).getTime());
	const search = branchView(roots, undefined, new Set(["late"]), true);
	expect(search.expand).toHaveLength(2);
	expect(search.items[0]?.children?.[0]?.children?.map((span) => span.value)).toStrictEqual([
		"late",
	]);
	expect(roots[0]?.children?.[0]?.children).toHaveLength(2);
	expect(search.items[0]?.children?.[0]?.children?.[0]?.start).toBe(40_000);
});
