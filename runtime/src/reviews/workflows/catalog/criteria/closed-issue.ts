import type { WorkflowData } from "#src/reviews/workflows/contract/checks.ts";

/** Asks whether people who come back to a closed issue can read how it ended. */
export default {
	name: "Closed issue",
	on: {
		item: "issue",
		events: ["closed", "new_version"],
	},
	reads: [
		{ partType: "text", required: true },
		{ partType: "comment", required: true },
		{ relation: "closes", required: true },
		{ relation: "duplicate", required: false },
	],
	criteria: [
		{
			key: "outcome-accounted",
			question: "Does the closed issue say how it ended?",
			expectation: "One can read what was done, and what happened to the rest.",
			appliesWhen:
				"The issue is closed, and it asked for something. A quick question that got its answer does not count.",
			instructions:
				"Read what the issue asked for. Then look for each part in the issue, in its comments and in the pull request that closed it: a ticked box, a sentence or a link. A reason for not doing it says how it ended, and so does a link to the issue that it repeats.",
			responsible: { scope: "ITEM", role: "closed_by" },
			basis: [{ kind: "PRACTICE", practice: "closed-issue-outcome-recorded" }],
			form: "RUBRIC",
			options: [
				{
					key: "only_closed",
					label: "Only that it is closed",
					description: "Nothing says what was done or why not.",
					example: "Ada closed this as completed.",
					interpretation: "NOT_MET",
				},
				{
					key: "rest_open",
					label: "What was done, but not the rest",
					description: "One reads what was done. A part that was asked for is not mentioned.",
					example: "3 of 4 points are ticked, and nobody mentions the export.",
					interpretation: "PARTLY_MET",
				},
				{
					key: "complete",
					label: "What was done and what happened to the rest",
					description: "One knows how each part ended.",
					example: "The search is live since today (#61). The export has its own issue now: #64.",
					interpretation: "MET",
				},
			],
		},
	],
} as const satisfies WorkflowData;
