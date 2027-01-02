import type { WorkflowData } from "#src/reviews/workflows/contract/checks.ts";

/** Runs on every change and applies only when a manifest of dependencies changes. */
export default {
	name: "Dependencies",
	on: {
		item: "pull_request",
		events: ["opened", "ready_for_review", "new_version"],
	},
	reads: [
		{ partType: "changed_file", required: true },
		{ partType: "text", required: true },
		{ partType: "commit", required: true },
	],
	criteria: [
		{
			key: "lockfile-agrees",
			question: "Do manifest and lockfile say the same?",
			expectation: "Manifest and lockfile say the same.",
			appliesWhen:
				"The change alters a manifest of dependencies, and the project tracks a lockfile for it.",
			instructions:
				"Compare each dependency that changed in the manifest with its entry in the lockfile. A range in the manifest agrees with a version inside it. A lockfile that changes alone agrees when its versions still fit the manifest.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "changes-dependencies-deliberately" }],
			form: "DECISION",
			options: [
				{
					key: "not_met",
					label: "Not met",
					description:
						"The lockfile misses a change of the manifest or has a version that does not fit.",
					example: "zod 4.1 in the manifest and 3.9 in the lockfile",
					interpretation: "NOT_MET",
				},
				{
					key: "met",
					label: "Met",
					description: "Each changed dependency fits its entry in the lockfile.",
					example: "zod ^4.1 in the manifest and 4.1.2 in the lockfile",
					interpretation: "MET",
				},
			],
		},
		{
			key: "dependency-reason",
			question: "Does it say what the dependency is for?",
			expectation:
				"The change says what the new dependency is for, or what the big update changes.",
			appliesWhen:
				"A person adds or replaces a dependency, or moves one to a new major version. Updates by a bot and small updates do not count.",
			instructions:
				"Look in the text, in the commits and next to the line in the manifest. The name of the package gives no reason. With several dependencies, one without a reason decides.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "changes-dependencies-deliberately" }],
			form: "DECISION",
			options: [
				{
					key: "not_met",
					label: "Not met",
					description: "One reads that it is there, but not what for.",
					example: "Add yaml-lite",
					interpretation: "NOT_MET",
				},
				{
					key: "met",
					label: "Met",
					description: "One sentence says what it is needed for, or what changes with the update.",
					example: "Add yaml-lite to change config files without losing the comments in them.",
					interpretation: "MET",
				},
			],
		},
	],
} as const satisfies WorkflowData;
