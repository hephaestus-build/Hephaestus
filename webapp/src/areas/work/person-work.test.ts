import { expect, it } from "vitest";
import { GITLAB_WORK_LOG, WORK_LOG } from "@/stories/activity-story-data";
import { personWorkGroups } from "./person-work";

it("keeps a person's open and other work separate for each source without claiming totals", () => {
	const asOf = new Date("2026-12-30T00:00:00Z");
	const [first, second] = personWorkGroups([...WORK_LOG, ...GITLAB_WORK_LOG], asOf);
	expect(first?.origin.sourceKey).not.toBe(second?.origin.sourceKey);
	for (const group of [first, second]) {
		expect(group?.open.content.map((item) => item.id)).toStrictEqual([
			"work:100",
			"work:102",
			"work:117",
		]);
		expect(group?.recent.content.map((item) => item.id)).toStrictEqual(["work:105", "work:113"]);
		expect(group?.open.total).toBeUndefined();
		expect(group?.recent.total).toBeUndefined();
	}
});
function firstWork() {
	const [event] = WORK_LOG;
	if (!event?.work) {
		throw new Error("Missing work fixture");
	}
	return { ...event, work: event.work };
}
it("uses the scoped item address and excludes unavailable work", () => {
	const event = firstWork();
	const [group] = personWorkGroups(
		[
			{ ...event, itemId: "scoped" },
			{ ...event, work: { ...event.work, reference: { availability: "UNAVAILABLE" } } },
		],
		new Date(0),
	);
	expect(group?.open.content.map((item) => item.reference.itemId)).toStrictEqual(["scoped"]);
});
