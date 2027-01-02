import { expect, it } from "vitest";

import { chooseSubject, openSubject, subjectAt, subjectOf } from "./question-subject";

const subject = (itemId: string) => ({ about: subjectAt(itemId), label: `#${itemId}` });

it("asks about the newest open level, and about a chosen part before it", () => {
	const closePage = openSubject("acme", subject("18"));
	const closeLevel = openSubject("acme", subject("19"));
	expect(subjectOf("acme")?.label).toBe("#19");
	expect(subjectOf("globex")).toBeUndefined();

	chooseSubject("acme", subject("20"));
	expect(subjectOf("acme")?.label).toBe("#20");
	chooseSubject("acme", undefined);
	closeLevel();
	expect(subjectOf("acme")?.label).toBe("#18");
	closePage();
	expect(subjectOf("acme")).toBeUndefined();

	// Other work that opens ends a choice that was never sent.
	chooseSubject("acme", subject("20"));
	openSubject("acme", subject("21"))();
	expect(subjectOf("acme")).toBeUndefined();
});

it("names only the item where the address of the part is too long for the server", () => {
	expect(subjectAt("18", { part: `file:${"a".repeat(600)}`, revision: null })).toStrictEqual({
		itemId: "18",
		part: undefined,
		revision: undefined,
	});
});
