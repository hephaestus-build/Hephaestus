import { expect, it, vi } from "vitest";
import { definitionOf, practiceVersion } from "@/mocks/fixtures/practice";
import { workflowPreview } from "./-workflow-preview";

const base = {
	...practiceVersion(definitionOf()),
	id: "13",
	number: 3,
	status: {
		state: "IN_USE",
		removed: false,
		needsExpectation: false,
		testState: "TESTED",
		workflow: { kind: "STANDARD", itemKind: "scm.pull_request" },
	},
} as const;
const draft = {
	...base,
	id: "14",
	number: 4,
	status: { ...base.status, state: "DRAFT", testState: "NOT_TESTED" },
} as const;
const previous = {
	...base,
	id: "10",
	number: 1,
	status: { ...base.status, state: "PUBLISHED" },
} as const;
const preview = {
	practiceState: "ACTIVE" as const,
	practiceSlug: "review",
	expectedVersionId: "13",
	current: base,
	candidate: draft,
	previousUse: previous,
	changedFields: [],
	choices: [],
	standardInstructions: "Give a reason.",
	targets: [
		{
			practiceSlug: "review",
			name: "Review",
			expectedVersionId: base.id,
			before: base,
			after: draft,
			testState: draft.status.testState,
			needsExpectation: true,
		},
		{
			practiceSlug: "test",
			name: "Test",
			expectedVersionId: "31",
			before: { ...base, id: "31" },
			after: { ...draft, id: "32" },
			testState: draft.status.testState,
			needsExpectation: false,
		},
	],
};
it("keeps each practice's own version and restores only the previous use of the open practice", () => {
	const view = workflowPreview(preview, { onPublish: vi.fn(), onUse: vi.fn(), onSave: vi.fn() });
	expect(view.candidate?.targets.map((target) => target.pin)).toStrictEqual([
		{ practiceSlug: "review", expectedVersionId: "13", versionId: "14" },
		{ practiceSlug: "test", expectedVersionId: "31", versionId: "32" },
	]);
	expect(view.previous?.targets.map((target) => target.pin)).toStrictEqual([
		{ practiceSlug: "review", expectedVersionId: "13", versionId: "10" },
	]);
});
it("uses the chosen package check and keeps shared draft targets separate from publication", () => {
	const onSave = vi.fn();
	const choice = {
		workflowVersionId: "74",
		key: "explanations",
		practiceKey: "check-why",
		name: "Explanations",
		version: 2,
		steps: ["Read the change"],
	};
	const view = workflowPreview(
		{
			...preview,
			choices: [
				{ key: "offered", practiceKey: "check-why", name: "Catalog offer", steps: [] },
				choice,
			],
		},
		{ onSave, onUse: vi.fn(), onPublish: vi.fn() },
	);
	expect(view.shared).toStrictEqual([
		{ practiceSlug: "test", expectedVersionId: "31", name: "Test" },
	]);
	const targets = [{ practiceSlug: "test", expectedVersionId: "31" }];
	expect(view.choices).toHaveLength(1);
	view.choices[0]?.onSave(targets);
	expect(onSave).toHaveBeenCalledWith({
		workflow: { workflowVersionId: "74", practiceKey: "check-why" },
		shared: targets,
	});
	const files = { "practice.md": "Work", "workflow.ts": "export default async () => [];" };
	view.onImport({ files }, targets);
	expect(onSave).toHaveBeenLastCalledWith({ files, shared: targets });
});

it("keeps a shared practice visible without borrowing another practice's version", () => {
	const view = workflowPreview(
		{
			...preview,
			targets: [
				...preview.targets.slice(0, 1),
				{
					practiceSlug: "test",
					name: "Test",
					expectedVersionId: "31",
					needsExpectation: false,
					testState: "NOT_TESTED",
					blockedReason: "There is no draft for this change.",
				},
			],
		},
		{ onSave: vi.fn(), onUse: vi.fn(), onPublish: vi.fn() },
	);
	expect(view.candidate?.targets[1]).toMatchObject({
		pin: { practiceSlug: "test", expectedVersionId: "31", versionId: undefined },
		blockedReason: "There is no draft for this change.",
		after: "No change",
	});
});
