import { expect, it } from "vitest";
import { GITLAB_WORK_LOG, WORK_LOG } from "@/stories/activity-story-data";
import { activityWorkPage, personWorkGroups } from "./person-work";

it("keeps a person's open and other work separate for each source without claiming totals", () => {
	const [first, second] = personWorkGroups([...WORK_LOG, ...GITLAB_WORK_LOG]);
	expect(first?.origin.sourceKey).not.toBe(second?.origin.sourceKey);
	for (const group of [first, second]) {
		expect(group?.open.content.map((item) => item.reference.id)).toStrictEqual([
			"100",
			"102",
			"117",
		]);
		expect(group?.recent.content.map((item) => item.reference.id)).toStrictEqual(["105", "113"]);
		expect(group?.open).not.toHaveProperty("total");
		expect(group?.recent).not.toHaveProperty("total");
	}
});
function firstWork([event] = WORK_LOG) {
	if (!event?.work) {
		throw new Error("Missing work fixture");
	}
	return { ...event, work: event.work };
}
it("uses the scoped item address and excludes unavailable work", () => {
	const event = firstWork();
	const [group] = personWorkGroups([
		{ ...event, itemId: "scoped" },
		{ ...event, work: { ...event.work, reference: { availability: "UNAVAILABLE" } } },
	]);
	expect(group?.open.content.map((item) => item.reference.itemId)).toStrictEqual(["scoped"]);
});

it("keeps the original order and cursor across sources without using activity group ids as addresses", () => {
	const event = firstWork();
	const other = firstWork(GITLAB_WORK_LOG);
	const last = {
		...event,
		itemId: undefined,
		work: { ...event.work, reference: { ...event.work.reference, itemId: undefined } },
	};
	const page = activityWorkPage(
		[{ ...event, itemId: "one" }, { ...other, itemId: "two" }, last],
		"next",
	);
	expect(page.content.map((item) => item.id)).toStrictEqual(["one", "two", ""]);
	expect(page.content[1]?.lastEventAt).toStrictEqual(other.lastOccurredAt);
	expect(page.nextCursor).toBe("next");
	expect(page).not.toHaveProperty("total");
});
