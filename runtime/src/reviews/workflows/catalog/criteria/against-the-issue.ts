import type { WorkflowData } from "#src/reviews/workflows/contract/checks.ts";

/** Holds a pull request next to the points of the issue that it implements. */
export default {
	name: "Against the issue",
	on: {
		item: "pull_request",
		events: ["opened", "ready_for_review", "edited", "new_version", "linked_issue_updated"],
	},
	reads: [
		{ partType: "text", required: true },
		{ relation: "closes", required: true },
		{ relation: "mentions", required: false },
		{ partType: "changed_file", required: true },
	],
	criteria: [
		{
			key: "criteria-named",
			question: "Does it say which points of the issue are done?",
			expectation:
				"The text says which points of the issue are done, and what happens with the rest.",
			appliesWhen:
				"The pull request is not a draft, and the issue that it implements lists several points that should be true at the end.",
			instructions:
				"Read the points of the issue, then the title and the text of the pull request. “All points are done” names them. Judge what the text says and not what the code does.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "honours-linked-issue-acceptance-criteria" }],
			form: "RUBRIC",
			options: [
				{
					key: "none",
					label: "No point named",
					description: "The text names no point of the issue.",
					example: "Closes #57",
					interpretation: "NOT_MET",
				},
				{
					key: "done_only",
					label: "The finished points only",
					description: "The text names what is done. Of the other points it says nothing.",
					example: "Login and password reset are done.",
					interpretation: "PARTLY_MET",
				},
				{
					key: "all",
					label: "Every point has its place",
					description:
						"One knows which points are done, and where the others went or why they were dropped.",
					example: "Done: login and password reset. The limit for failed attempts moved to #61.",
					interpretation: "MET",
				},
			],
		},
		{
			key: "criterion-delivered",
			question: "Does the change do what this point of the issue asks?",
			expectation: "The change does what this point of the issue asks.",
			appliesWhen:
				"The pull request is not a draft, and its text does not leave this point for later or drop it. If the text says “Part of” an issue, only the points that it calls done apply.",
			instructions:
				"Take one point of the issue at a time and quote it exactly. Look for the code or the test that makes it true. If the point can only be seen in the running product, the question stays open.",
			requirement: "acceptance_criterion",
			responsible: { scope: "ITEM", role: "author" },
			learning: ["honours-linked-issue-acceptance-criteria"],
			form: "DECISION",
			options: [
				{
					key: "not_met",
					label: "Not met",
					description: "The change does not do it, or does something else.",
					example: "An empty export still downloads an empty file.",
					interpretation: "NOT_MET",
				},
				{
					key: "met",
					label: "Met",
					description: "One can point to the place in the change that does it.",
					example: "An empty export shows a message: export.ts.",
					interpretation: "MET",
				},
			],
		},
	],
} as const satisfies WorkflowData;
