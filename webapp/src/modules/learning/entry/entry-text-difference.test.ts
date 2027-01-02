import { describe, expect, it } from "vitest";
import type { ShownText } from "@/api/types.gen";

import {
	differingParts,
	entryTextDifference,
	foldUnchanged,
	lineDiff,
} from "./entry-text-difference";
import { firstText } from "./what-helps";

const text = (lines: readonly string[]) => lines.join("\n");
const replaceLine = (lines: readonly string[], at: number, line: string) =>
	lines.map((current, index) => (index === at ? line : current));
const compared = (ours: string, offered: string) => {
	const lines = lineDiff(ours, offered);
	if (lines === "TOO_LONG") {
		throw new Error("The texts are too long to compare");
	}
	return lines;
};
const marked = (ours: string, offered: string) =>
	compared(ours, offered).map(
		(line) => `${{ SAME: " ", OURS: "-", NEW: "+" }[line.change]}${line.text}`,
	);

const content = (rest: Partial<ShownText>): ShownText => ({
	...firstText("PRACTICE", "Keep the change reviewable"),
	summary: "A reviewer can read it in one sitting.",
	page: "## Why\n\nA small change gets a real review.",
	pictures: [],
	placeHidden: false,
	...rest,
});

describe("lineDiff", () => {
	it("keeps the lines that both texts have and puts ours before the new ones", () => {
		expect(marked(text(["a", "b", "c", "d"]), text(["a", "x", "y", "d"]))).toStrictEqual([
			" a",
			"-b",
			"-c",
			"+x",
			"+y",
			" d",
		]);
	});

	it("finds a line that moved between two equal lines", () => {
		expect(marked(text(["a", "b", "c", "e"]), text(["a", "c", "d", "e"]))).toStrictEqual([
			" a",
			"-b",
			" c",
			"+d",
			" e",
		]);
	});

	it("reads a page that was empty as no line", () => {
		expect(marked("", text(["a", "b"]))).toStrictEqual(["+a", "+b"]);
		expect(marked(text(["a", "b"]), "")).toStrictEqual(["-a", "-b"]);
	});

	it("does not count a last line break or the line ends of another system", () => {
		expect(marked("a\r\nb\n", "a\nb")).toStrictEqual([" a", " b"]);
	});

	it("keeps an empty line between two paragraphs", () => {
		expect(marked(text(["a", "", "b"]), text(["a", "", "c"]))).toStrictEqual([
			" a",
			" ",
			"-b",
			"+c",
		]);
	});

	it("does not compare two pages whose differing part is too long", () => {
		const ours = Array.from({ length: 1200 }, (_line, index) => `ours ${index}`);
		const offered = Array.from({ length: 1200 }, (_line, index) => `new ${index}`);

		expect(
			lineDiff(
				text(["first", ...ours, "in both", "last"]),
				text(["first", "in both", ...offered, "last"]),
			),
		).toBe("TOO_LONG");
		expect(
			differingParts(
				entryTextDifference(content({ page: text(ours) }), content({ page: text(offered) })),
			),
		).toStrictEqual(["page"]);
	});

	it("compares two long pages whose differing part is short", () => {
		const long = Array.from({ length: 1500 }, (_line, index) => `line ${index}`);

		expect(
			marked(text(long), text(replaceLine(long, 700, "another line"))).slice(699, 703),
		).toStrictEqual([" line 699", "-line 700", "+another line", " line 701"]);
	});
});

describe("foldUnchanged", () => {
	const numbered = Array.from({ length: 12 }, (_line, index) => `line ${index + 1}`);

	it("keeps two lines around a difference and counts the rest", () => {
		const changed = replaceLine(numbered, 5, "another line 6");
		const folded = foldUnchanged(compared(text(numbered), text(changed)));
		expect(folded).toStrictEqual([
			{ change: "SKIPPED", count: 3 },
			{ change: "SAME", text: "line 4" },
			{ change: "SAME", text: "line 5" },
			{ change: "OURS", text: "line 6" },
			{ change: "NEW", text: "another line 6" },
			{ change: "SAME", text: "line 7" },
			{ change: "SAME", text: "line 8" },
			{ change: "SKIPPED", count: 4 },
		]);
	});

	it("shows one hidden line in place of its count", () => {
		const changed = replaceLine(replaceLine(numbered, 0, "a"), 6, "b");
		const folded = foldUnchanged(compared(text(numbered), text(changed)));
		expect(folded.filter((line) => line.change === "SKIPPED")).toStrictEqual([
			{ change: "SKIPPED", count: 3 },
		]);
		expect(folded).toContainEqual({ change: "SAME", text: "line 4" });
	});
});

describe("entryTextDifference", () => {
	it("names no part for the same text", () => {
		const difference = entryTextDifference(content({}), content({}));
		expect(differingParts(difference)).toStrictEqual([]);
		expect(difference.page).toBeNull();
	});

	it("names each part that differs", () => {
		const difference = entryTextDifference(
			content({ pictures: [{ fileName: "a.svg", svg: "<svg/>", digest: "1" }] }),
			content({ name: "Keep it small", summary: "Shorter.", page: "## Why\n\nNew." }),
		);
		expect(differingParts(difference)).toStrictEqual(["name", "summary", "page", "pictures"]);
	});

	it("names what an activity says beside its summary", () => {
		const difference = entryTextDifference(
			content({ doneWhen: "It fails.", minutes: 10 }),
			content({ doneWhen: "It fails once.", minutes: 10 }),
		);
		expect(differingParts(difference)).toStrictEqual(["done when"]);
	});

	it("sorts the pictures into new, gone and drawn again, by their digest", () => {
		const difference = entryTextDifference(
			content({
				pictures: [
					{ fileName: "kept.svg", svg: "<svg/>", digest: "1" },
					{ fileName: "gone.svg", svg: "<svg/>", digest: "1" },
					{ fileName: "drawn-again.svg", svg: "<svg/>", digest: "1" },
				],
			}),
			content({
				pictures: [
					{ fileName: "kept.svg", svg: "<svg></svg>", digest: "1" },
					{ fileName: "drawn-again.svg", svg: "<svg><path/></svg>", digest: "2" },
					{ fileName: "new.svg", svg: "<svg/>", digest: "1" },
				],
			}),
		);
		expect(difference.pictures).toStrictEqual({
			added: ["new.svg"],
			removed: ["gone.svg"],
			changed: ["drawn-again.svg"],
		});
	});

	it("reads a competency without a page as an empty page", () => {
		const difference = entryTextDifference(content({ page: null }), content({ page: "A page." }));
		expect(difference.page).toStrictEqual([{ change: "NEW", text: "A page." }]);
		expect(entryTextDifference(content({ page: null }), content({ page: "" })).page).toBeNull();
	});
});
