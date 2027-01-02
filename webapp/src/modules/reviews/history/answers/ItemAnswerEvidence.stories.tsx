import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import type { RecordedCheck, WorkFinding } from "@/api/types.gen";
import { PartOnly } from "@/domain/evidence/evidence-scope";
import { exampleEvidence } from "@/stories/integrations/item-page-parts";
import { minutesBefore } from "@/stories/story-clock";

import { ItemAnswerEvidence } from "./ItemAnswerEvidence";

const first = exampleEvidence({
	partType: "changed_file",
	partKey: "src/route-editor/route.ts",
	side: "NEW",
	startLine: 24,
	endLine: 24,
	quote: "save(stops);",
	version: "0c1d2e3..1aa74c3",
	url: "https://github.com/atlas/web/pull/18",
});
const second = { ...first, startLine: 31, endLine: 33, quote: "await reload();" };
const why = "Both calls can fail, and the rider sees nothing.";
const check: RecordedCheck = {
	id: "check-1",
	status: "ANSWERED",
	optionKey: "no",
	explanation: why,
	fromPerson: false,
	recordedAt: minutesBefore(18),
	people: [],
	evidence: [first, second],
	disputes: [],
};
const finding: WorkFinding = {
	id: "finding-1",
	versionId: "version-1",
	quoteHidden: false,
	kind: "NEGATIVE",
	state: "ACTIVE",
	statement: "A failed save leaves the rider without a message.",
	basis: [],
	learning: [],
	explains: [check.id],
	evidence: [first],
	disputes: [],
};

const meta = preview.meta({
	component: ItemAnswerEvidence,
	parameters: { layout: "padded" },
	args: { check, findings: [] },
});

/** The page shows none of the places here, so each one stands with its words. */
export const SeveralPlaces = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText(why)).toAppearBefore(canvas.getByText("save(stops);"));
		await expect(canvas.getByText("src/route-editor/route.ts, lines 31–33")).toBeVisible();
	},
});

/** A Finding has its own words and its own place. The answer does not repeat that place. */
export const WithFinding = meta.story({
	args: { findings: [finding] },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText(finding.statement)).toBeVisible();
		await expect(canvas.getAllByText("save(stops);")).toHaveLength(1);
		await expect(canvas.getByText("await reload();")).toBeVisible();
	},
});

/** The answer is about one file of the change, so the file is named. */
export const AboutOnePart = meta.story({
	args: {
		check: {
			...check,
			partType: "changed_file",
			partKey: "src/route-editor/route.ts",
			evidence: [],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("File src/route-editor/route.ts")).toBeVisible();
		await expect(canvas.queryByRole("list")).toBeNull();
	},
});

/** Work that the reader cannot open stays closed. */
export const ClosedSource = meta.story({
	args: {
		check: {
			...check,
			evidence: [{ kind: "LOCATION", ofReviewedWork: false, open: false, quoteErased: false }],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/work that you can’t open/u)).toBeVisible();
	},
});

/** One open part of the work shows only what belongs to it. */
export const OnAnotherPart = meta.story({
	args: { findings: [finding] },
	render: (args) => (
		<PartOnly value>
			<ItemAnswerEvidence {...args} />
		</PartOnly>
	),
	play: async ({ canvasElement }) => {
		await expect(canvasElement).not.toHaveTextContent(finding.statement);
		await expect(canvasElement).not.toHaveTextContent(why);
	},
});
