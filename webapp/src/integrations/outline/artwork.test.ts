import { expect, it } from "vitest";
import { adapter } from "./artwork";
import { Edit, Publish } from "./foundations/glyphs";

it("gives publication priority over later document revisions", () => {
	expect(adapter.activity("PUBLISHED")).toStrictEqual({
		label: "Published",
		icon: Publish,
		noun: { one: "document publication", many: "document publications" },
		decisive: true,
	});
	expect(adapter.activity("REVISED")).toStrictEqual({
		label: "Revised",
		icon: Edit,
		noun: { one: "revision", many: "revisions" },
		decisive: false,
	});
	expect(adapter.activity("CREATED")).toBeUndefined();
});
