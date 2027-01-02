import { describe, expect, it } from "vitest";

import { addressOf, placeOf } from "./work-place";

const ORIGIN = "https://hephaestus.example";
const ITEM = `${ORIGIN}/w/acme/work/items/42`;

describe("the address of a place in our work", () => {
	it.each([
		["", null, null],
		["#file:src/A%20b.java", "file", "src/A b.java"],
		["#file:src/a%23b.ts", "file", "src/a#b.ts"],
		["#at:COMMENT:12", "at:COMMENT", "12"],
	])("keeps the part %s in both directions", (hash, partType, partKey) => {
		const place = { itemId: "42", partType, partKey };
		expect(placeOf(`${ITEM}${hash}`, "acme", ORIGIN)).toStrictEqual(place);
		expect(addressOf(place, "acme", ORIGIN)).toBe(`${ITEM}${hash}`);
	});

	it.each([
		["another workspace", `${ORIGIN}/w/other/work/items/42`],
		["another server", "https://elsewhere.example/w/acme/work/items/42"],
		["another page", `${ORIGIN}/w/acme/work`],
		["no number", `${ORIGIN}/w/acme/work/items/42/edit`],
		["a script", "javascript:alert(1)"],
		["words", "the commit from Monday"],
	])("takes no address of %s", (_name, address) => {
		expect(placeOf(address, "acme", ORIGIN)).toBeNull();
	});

	it("opens the whole item for a part that it does not know", () => {
		expect(placeOf(`${ITEM}#%E0%A4%A`, "acme", ORIGIN)).toStrictEqual({
			itemId: "42",
			partType: null,
			partKey: null,
		});
	});
});
