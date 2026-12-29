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
		expect(documentOutline("Last updated versions appear here.").facts.updated).toBeUndefined();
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

	it("reads the date, the operator and the contact that the document states", () => {
		const { facts } = documentOutline(
			"_Last updated: 2026-12-04._\n\nWrite to [us](mailto:other@orbit.example).\n\n## 1. Controller\n\nThe controller is:\n\nOrbit Labs GmbH  \nMusterstraße 1\n\n[privacy@orbit.example](mailto:privacy@orbit.example)\n",
		);
		expect(facts).toStrictEqual({
			updated: "4 December 2026",
			responsible: "Orbit Labs GmbH",
			contact: "privacy@orbit.example",
		});
	});

	it("prefers the address below a heading about the contact", () => {
		const { facts } = documentOutline(
			"## Controller\n\nOrbit Labs GmbH  \nhello@orbit.example\n\n### Privacy contact\n\nWrite to privacy@orbit.example.\n",
		);
		expect(facts.contact).toBe("privacy@orbit.example");
	});

	it("leaves out a fact that the document does not state", () => {
		expect(documentOutline("Text.\n\n## Data\n\nWe keep it.\n").facts).toStrictEqual({
			updated: undefined,
			responsible: undefined,
			contact: undefined,
		});
	});
});
