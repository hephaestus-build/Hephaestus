import { cleanup, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it } from "vitest";

import type { WorkEvidence } from "@/api/types.gen";

import { type Citable, CitablePart, CitableParts } from "@/domain/items/ArrivalTarget";
import { articleRef } from "@/domain/items/token-fixtures";
import { changedLines, useEvidencePlace } from "./finding-destination";

afterEach(cleanup);

const evidence = (place: Partial<WorkEvidence>): WorkEvidence => ({
	kind: "LOCATION",
	ofReviewedWork: true,
	open: true,
	quoteErased: false,
	...place,
});

function Place({ of }: { of: WorkEvidence }) {
	const place = useEvidencePlace(of);
	return (
		<output>{place ? `${place.label} ${place.anchor ?? "without anchor"}` : "no place"}</output>
	);
}

/** Where the page puts the evidence while it shows these parts at version "v2". */
function placeOf(place: Partial<WorkEvidence>, ...parts: Citable[]) {
	render(
		<CitableParts revision="v2">
			{parts.map((part, index) => (
				<CitablePart key={index} {...part} />
			))}
			<Place of={evidence(place)} />
		</CitableParts>,
	);
	return screen.getByRole("status").textContent;
}

const message = { messageTs: "17.1", text: "I can reproduce it on staging." };
const comment = { partType: "comment", partKey: "17.1", quote: "reproduce it" };
const passage = { passage: "Retry twice. Then stop.", heading: "Retries" };
const text = { partType: "text", version: "v2", quote: "Retry twice." };
const sticky = { id: "4:2", kind: "sticky", text: "Users leave here" };
const section = { section: { id: "4:1", title: "Journey", elements: [sticky] } };
const node = { partType: "node", partKey: "4:2", version: "v2", quote: "leave here" };

describe("the place on the page that a finding points at", () => {
	it.each<[string, Partial<WorkEvidence>, Citable, string]>([
		["a message by its words", comment, message, "View message message:17.1"],
		["a passage by its heading", text, passage, "View passage passage:Retries"],
		[
			"a passage without a heading",
			text,
			{ passage: passage.passage },
			"View passage without anchor",
		],
		["a sticky note of a section", node, section, "Journey sticky:4:2"],
		[
			"another element by its section",
			node,
			{ section: { id: "4:1", elements: [{ ...sticky, kind: "text" }] } },
			"View section section:4:1",
		],
	])("is %s", (_, cited, part, expected) => {
		expect(placeOf(cited, part)).toBe(expected);
	});

	it.each<[string, Partial<WorkEvidence>, Citable]>([
		["the message was edited", comment, { ...message, text: "Solved." }],
		["another message has the words", comment, { ...message, messageTs: "18.1" }],
		["the evidence has no quote", { ...comment, quote: undefined }, message],
		["the page shows another version", { ...text, version: "v1" }, passage],
		["the passage has the words twice", text, { passage: "Retry twice. Retry twice." }],
		[
			"another passage of the document has the words too",
			text,
			{ ...passage, documentText: "Retry twice. Then stop. Retry twice." },
		],
		[
			"the words of the element changed",
			node,
			{ section: { ...section.section, elements: [{ ...sticky, text: "Users stay" }] } },
		],
		["the evidence names no element", { ...node, partType: "text" }, section],
	])("is nowhere when %s", (_, cited, part) => {
		expect(placeOf(cited, part)).toBe("no place");
	});

	it("is nowhere when two parts of the page match", () => {
		expect(placeOf(text, passage, { ...passage, heading: "Limits" })).toBe("no place");
	});
});

describe("the changed lines that a finding names", () => {
	const cited = evidence({
		partType: "changed_file",
		partKey: "src/retry.ts",
		side: "NEW",
		startLine: 7,
		version: "base..head",
	});

	it("are one line at the head of the change when the evidence has no last line", () => {
		expect(changedLines(cited, articleRef)).toMatchObject({
			path: "src/retry.ts",
			startLine: 7,
			endLine: 7,
			version: "head",
		});
	});

	it.each(["partKey", "side", "startLine", "version"] as const)(
		"are unknown when the evidence has no %s",
		(field) => {
			expect(changedLines({ ...cited, [field]: undefined }, articleRef)).toBeUndefined();
		},
	);
});
