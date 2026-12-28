import { describe, expect, it } from "vitest";

import { documentOutline, withoutDate } from "./document-outline";

describe("documentOutline", () => {
	it("takes the first heading as the title and splits the text at its sections", () => {
		const { title, intro, sections } = documentOutline(
			"# Privacy at Orbit\n\nText.\n\n## 1. Who *we* are\n\n### Detail\n\n## [Your rights](/x)\n\nMany.\n",
		);
		expect(title).toBe("Privacy at Orbit");
		expect(intro).toBe("Text.");
		expect(sections).toStrictEqual([
			{ id: "1-who-we-are", label: "1. Who we are", markdown: "### Detail" },
			{ id: "your-rights", label: "Your rights", markdown: "Many." },
		]);
	});

	it("gives two sections of the same name different fragments", () => {
		expect(
			documentOutline("## Contact\n\n## Contact\n").sections.map(({ id }) => id),
		).toStrictEqual(["contact", "contact-2"]);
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

	it("leaves out a fact that the document does not state", () => {
		expect(documentOutline("Text.\n\n## Data\n\nWe keep it.\n").facts).toStrictEqual({
			updated: undefined,
			responsible: undefined,
			contact: undefined,
		});
	});
});

describe("withoutDate", () => {
	it("drops the line of the date and keeps a sentence that states it", () => {
		expect(withoutDate("_Last updated: 2026-12-04._\n\nText.")).toBe("Text.");
		expect(withoutDate("Last updated: 2026-12-04 (section 3).")).toBe(
			"Last updated: 2026-12-04 (section 3).",
		);
	});
});
