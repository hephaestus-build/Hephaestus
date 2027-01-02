import { expect, it } from "vitest";
import { contents, headingSlug, passages, passageUnder, sections } from "./passages";

it("splits paragraphs and headings at blank lines", () => {
	expect(passages("# Title\n\nFirst line\nsecond line.\n\n\nNext.")).toStrictEqual([
		"# Title",
		"First line\nsecond line.",
		"Next.",
	]);
});

it("keeps a fenced block whole, also with a blank line inside", () => {
	expect(passages("Before\n\n```\na\n\nb\n```\n\nAfter")).toStrictEqual([
		"Before",
		"```\na\n\nb\n```",
		"After",
	]);
});

it("keeps a loose list and an indented continuation in one block", () => {
	expect(passages("1. One\n\n2. Two\n\n   More about two.\n\nAfter")).toStrictEqual([
		"1. One\n\n2. Two\n\n   More about two.",
		"After",
	]);
});

it("returns nothing for a blank text", () => {
	expect(passages(" \n\n")).toStrictEqual([]);
});

it("finds the blocks under one heading, with its deeper headings", () => {
	const text = "Intro\n\n# One\n\nA\n\n## Deeper\n\nB\n\n# Two\n\nC";
	expect(passageUnder(text, "One")).toStrictEqual(["# One", "A", "## Deeper", "B"]);
	expect(passageUnder(text, "Deeper")).toStrictEqual(["## Deeper", "B"]);
	expect(passageUnder(text, "Two")).toStrictEqual(["# Two", "C"]);
	expect(passageUnder(text, "Three")).toBeUndefined();
	expect(passageUnder(text, "Intro")).toBeUndefined();
});

it("lists each heading once with its rank, and none from a code block", () => {
	expect(contents("# One\n\n```\n# not a heading\n```\n\n## Deeper ##\n\n# One")).toStrictEqual([
		{ words: "One", rank: 1 },
		{ words: "Deeper", rank: 2 },
	]);
});

it("names a heading in lower case with hyphens", () => {
	expect(headingSlug("Duplicates")).toBe("duplicates");
	expect(headingSlug("  What the rider sees?  ")).toBe("what-the-rider-sees");
	expect(headingSlug("Zurück & Übersicht 2")).toBe("zurück-übersicht-2");
});

it("nests each heading under the heading above it, and names a repeated heading once", () => {
	expect(sections("Lead\n\n# One\n\na\n\n## Deep\n\nb\n\n# One\n\nc")).toStrictEqual([
		"Lead",
		{ slug: "one", parts: ["# One", "a", { slug: "deep", parts: ["## Deep", "b"] }] },
		{ slug: "", parts: ["# One", "c"] },
	]);
});
