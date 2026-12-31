import { assert, expect, it } from "vitest";
import type { FigJamNode } from "@/api/types.gen";
import { boardGroups, boardPart, everyGroup, notesOf } from "./board-groups";

const section = (id: string, name: string, parentId?: string): FigJamNode => ({
	kind: "SECTION",
	id,
	name,
	parentId,
});
const note = (id: string, text: string, parentId?: string, cellId?: string): FigJamNode => ({
	kind: "NOTE",
	form: "sticky",
	id,
	text,
	parentId,
	cellId,
});
const nodes: FigJamNode[] = [
	section("1:1", "Plan"),
	note("1:2", "On the board, in no section"),
	section("1:3", "Risks", "1:1"),
	note("1:4", "Snow", "1:3"),
	note("1:5", "  ", "1:3"),
	{
		kind: "TABLE",
		id: "1:6",
		parentId: "1:1",
		rows: 1,
		columns: 2,
		headerRow: false,
		headerColumn: false,
		cells: [{ id: "1:7", row: 0, column: 0, text: "Monday" }],
	},
	note("1:8", "Call the operator", "1:1", "1:7"),
	{
		kind: "CONNECTOR",
		id: "1:9",
		text: "",
		from: { kind: "ELEMENT", elementId: "1:4" },
		to: { kind: "OUTSIDE" },
	},
];

it("puts each element into its section, its table cell, or after every section", () => {
	const groups = boardGroups({ nodes });
	expect(everyGroup(groups).map((group) => group.section?.name)).toStrictEqual([
		"Plan",
		"Risks",
		undefined,
	]);
	const [plan, loose] = groups;
	assert.isDefined(plan);
	expect(plan.notes).toHaveLength(0);
	expect(notesOf(plan).map(({ text }) => text)).toStrictEqual(["Call the operator"]);
	expect(plan.sections[0]?.notes.map(({ text }) => text)).toStrictEqual(["Snow"]);
	expect(loose?.notes.map(({ id }) => id)).toStrictEqual(["1:2"]);
	expect(loose?.connectors[0]).toMatchObject({ from: "Snow", to: "an item that was not sent" });
});

it("finds a part by an id with colons, and refuses what has no words", () => {
	expect(boardPart("sticky:1:8", { nodes })?.sticky?.text).toBe("Call the operator");
	expect(boardPart("section:1:3", { nodes })?.group.section?.name).toBe("Risks");
	for (const anchor of ["sticky:1:5", "sticky:1:9", "section:1:2", "section:", "passage:Plan"]) {
		expect(boardPart(anchor, { nodes })).toBeNull();
	}
});
