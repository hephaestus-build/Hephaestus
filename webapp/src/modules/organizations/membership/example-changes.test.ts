import { expect, it } from "vitest";
import { exampleChanges } from "./example-changes";

it("names the two changes as the first registered tool with changes names them", () => {
	const example = exampleChanges();
	expect(example.coupon.reference.nativeLabel).toBe("#28");
	expect(example.work.reference.nativeLabel).toBe("#34");
	expect(example.place.noun.one).toBe("repository");
	expect(example.noun.one).toBe("pull request");
});
