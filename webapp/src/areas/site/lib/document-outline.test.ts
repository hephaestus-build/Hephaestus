import { describe, expect, it } from "vitest";

import { documentOutline } from "./document-outline";

describe("documentOutline", () => {
	it("takes the first heading as the title and splits the text at its sections", () => {
		const { title, intro, sections } = documentOutline(
			"# Privacy at Orbit\n\nText.\n\n## 1. Who *we* are\n\n### Detail\n\n## [Your rights](/x)\n\nMany.\n",
		);
		expect(title).toBe("Privacy at Orbit");
		expect(intro).toBe("Text.");
		expect(sections).toStrictEqual([
			{
				id: "1-who-we-are",
				label: "1. Who we are",
				markdown: "### Detail",
				headings: [{ id: "detail", label: "Detail" }],
			},
			{ id: "your-rights", label: "Your rights", markdown: "Many.", headings: [] },
		]);
	});

	it("gives headings of the same name different fragments", () => {
		const { sections } = documentOutline("## Contact\n\n### Contact\n\n## Contact\n");
		expect(sections.map(({ id }) => id)).toStrictEqual(["contact", "contact-3"]);
		expect(sections[0]?.headings).toStrictEqual([{ id: "contact-2", label: "Contact" }]);
		const numbered = documentOutline("## Contact\n\n## Contact\n\n## Contact 2\n").sections;
		expect(numbered.map(({ id }) => id)).toStrictEqual(["contact", "contact-2", "contact-2-2"]);
	});

	it("finds a heading above the first section, and keeps an underscore inside a word", () => {
		const { introHeadings, sections } = documentOutline("### _Contact_\n\n## snake_case name\n");
		expect(introHeadings).toStrictEqual([{ id: "contact", label: "Contact" }]);
		expect(sections[0]?.label).toBe("snake_case name");
	});

	it("leaves out the line of the date and keeps a sentence that states it", () => {
		expect(documentOutline("_Last updated: 2026-12-04._\n\nText.").intro).toBe("Text.");
		expect(documentOutline("Last updated: 2026-12-04 (section 3).").intro).toBe(
			"Last updated: 2026-12-04 (section 3).",
		);
		expect(documentOutline("Last updated versions appear here.").updated).toBeUndefined();
	});

	it("reads no heading inside a code block", () => {
		const { intro, sections } = documentOutline("```sh\n## not a heading\n```\n");
		expect(sections).toStrictEqual([]);
		expect(intro).toContain("## not a heading");
	});

	it("gives each part the link definitions of the document", () => {
		const { intro, sections } = documentOutline(
			"See [us][a].\n\n## More\n\n[Here][a].\n\n[a]: https://orbit.example\n",
		);
		expect(intro).toBe("See [us][a].\n\n\n[a]: https://orbit.example");
		expect(sections[0]?.markdown).toContain("[a]: https://orbit.example");
	});

	it("reads only a date that stands above the first section", () => {
		expect(documentOutline("# Notice\n\nLast updated: 2026-11-03\n\n## Data\n").updated).toBe(
			"3 November 2026",
		);
		expect(
			documentOutline("Text.\n\n## History\n\nLast updated: 2026-11-03\n").updated,
		).toBeUndefined();
	});
});
