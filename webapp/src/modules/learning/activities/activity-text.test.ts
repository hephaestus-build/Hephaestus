import { describe, expect, it } from "vitest";

import { textProblems } from "@/modules/learning/entry/entry-text";
import { firstText } from "@/modules/learning/entry/what-helps";
import { activityText } from "./activity-text";

const activity = { ...firstText("ACTIVITY", "Split your next change"), summary: "In two parts." };
const problems = (rest: Partial<typeof activity>) =>
	textProblems({ ...activity, ...rest }, activityText).map(({ field, inDraft = false }) => ({
		field,
		inDraft,
	}));

describe("activityText", () => {
	it("needs a Done when to be published, and no page and no minutes", () => {
		expect(problems({})).toStrictEqual([{ field: "doneWhen", inDraft: false }]);
		expect(problems({ doneWhen: "Each part is merged alone." })).toStrictEqual([]);
	});

	it.each([0, 601, 2.5])("keeps %s minutes out of a draft too", (minutes) => {
		expect(problems({ doneWhen: "It is merged.", minutes })).toStrictEqual([
			{ field: "minutes", inDraft: true },
		]);
	});

	it.each([1, 600])("takes %s minutes", (minutes) => {
		expect(problems({ doneWhen: "It is merged.", minutes })).toStrictEqual([]);
	});
});
