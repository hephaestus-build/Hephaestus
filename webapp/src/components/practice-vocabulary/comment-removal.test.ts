import { describe, expect, it } from "vitest";

import { REMOVE_COMMENT_CHOICE, removalChoice } from "./comment-removal";

describe("the choice to remove the comment", () => {
	it("is there when a disagreement with this card can remove a comment", () => {
		expect(removalChoice({ copyState: "POSTED", removable: true })).toBe(REMOVE_COMMENT_CHOICE);
	});

	it("is not there for a comment on the work that makes only other points", () => {
		expect(removalChoice({ copyState: "POSTED", removable: false })).toBeUndefined();
	});

	it("is not there for a card without a copy", () => {
		expect(removalChoice(undefined)).toBeUndefined();
	});
});
