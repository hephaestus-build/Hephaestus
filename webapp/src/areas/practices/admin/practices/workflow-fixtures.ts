import { fn } from "storybook/test";
import type { WorkflowSetup } from "./WorkspacePracticeWorkflow";

export const openPractice = {
	name: "Explain the change",
	pin: { practiceSlug: "explain", expectedVersionId: "12", versionId: "15" },
	before: "Version 3 · Standard 1",
	after: "Version 4 · Standard 2",
	testState: "NOT_TESTED",
	needsExpectation: true,
} as const;
export const sharedPractice = {
	...openPractice,
	name: "Describe the test",
	pin: { practiceSlug: "test", expectedVersionId: "14", versionId: "16" },
	before: "Version 1 · Standard 1",
	after: "Version 2 · Standard 2",
	needsExpectation: false,
	testState: "NOT_NEEDED",
} as const;
export const draft = {
	kind: "draft",
	title: "Version 4 · Standard 2",
	differences: [
		{
			field: "What to look for",
			before: "Check for a summary.",
			after: "Check for a summary and a reason.",
		},
	],
	targets: [openPractice, sharedPractice],
	onTest: fn(),
	onCompare: fn(),
	onPublish: fn(),
} satisfies NonNullable<WorkflowSetup["candidate"]>;
export const workflow = {
	status: "ready" as const,
	practiceSlug: "explain",
	current: {
		title: "Version 3 · Standard 1",
		description: "From the catalog. Checks pull requests and merge requests.",
		testState: "TESTED" as const,
	},
	standard: { instructions: "Check for a summary and a reason.", onSave: fn() },
	candidate: draft,
	previous: {
		kind: "published",
		title: "version 2 · Standard 1",
		targets: [
			{
				...openPractice,
				after: "Version 2 · Standard 1",
				pin: { ...openPractice.pin, versionId: "9" },
				testState: "TESTED",
			},
		],
		differences: [
			{
				field: "What to look for",
				before: "Check for a summary.",
				after: "Check for a short title.",
			},
		],
		onUse: fn(),
	},
	pending: false,
	onImport: fn(),
} satisfies WorkflowSetup & { status: "ready" };
