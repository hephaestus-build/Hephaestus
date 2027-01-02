import type { WorkflowData } from "#src/reviews/workflows/contract/checks.ts";

/** Reads each commit that stays in the history. */
export default {
	name: "Commits",
	on: {
		item: "pull_request",
		events: ["opened", "ready_for_review", "new_version"],
	},
	reads: [
		{ partType: "commit", required: true },
		{ partType: "text", required: false },
		{ partType: "changed_file", required: false },
		{ relation: "contained_in", required: false },
	],
	criteria: [
		{
			key: "subject-clarity",
			question: "Does the subject say what the commit does?",
			expectation: "Whoever reads only the subject knows what the commit does.",
			appliesWhen:
				"The commit stays in the history. It is no merge commit and no “fixup!” commit. It does not apply when the project squashes at the merge, because then the title of the pull request stays.",
			instructions:
				"Judge the first line alone, as in a long list. Short is fine. A prefix such as “feat:” does not replace the words after it, and a missing prefix is no fault. How the last pull requests were merged shows whether the project squashes. It does when at least four in five were squashed, and it does not when at most one in five was. Between the two, with fewer than five merges, or without that fact, the question stays open. That says nothing about the author.",
			subject: "commit",
			responsible: { scope: "SUBJECT", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "commit-subjects-explain-each-change" }],
			form: "RUBRIC",
			options: [
				{
					key: "empty",
					label: "Says nothing",
					description: "It names no thing, is cut off, or is only a number.",
					example: "fix",
					interpretation: "NOT_MET",
				},
				{
					key: "broad",
					label: "Could mean many things",
					description:
						"It names an area or an action, but one has to open the commit to know what it does.",
					example: "Improve service",
					interpretation: "NOT_MET",
				},
				{
					key: "clear",
					label: "Clear",
					description: "One knows what was done and to what.",
					example: "Add a timeout to the upload call",
					interpretation: "MET",
				},
			],
		},
		{
			key: "one-change",
			question: "Does it hold one change?",
			expectation: "The commit holds one change, and everything that belongs to it.",
			appliesWhen:
				"The commit stays in the history. It is no merge commit and no “fixup!” commit. It does not apply when the project squashes at the merge.",
			instructions:
				"Ask whether one could undo the commit without losing something unrelated. The number of files says nothing. Look at the other commits before you say that a part is missing here. How the last pull requests were merged shows whether the project squashes. It does when at least four in five were squashed, and it does not when at most one in five was. Between the two, with fewer than five merges, or without that fact, the question stays open. That says nothing about the author.",
			subject: "commit",
			responsible: { scope: "SUBJECT", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "commits-are-atomic-and-cohesive" }],
			form: "RUBRIC",
			options: [
				{
					key: "several",
					label: "Several changes",
					description: "It holds two or more changes that make sense alone.",
					example: "Fix paging, reformat",
					interpretation: "NOT_MET",
				},
				{
					key: "with_a_stray",
					label: "One change and a small unrelated one",
					description:
						"Next to the change there is something small that has nothing to do with it.",
					example: "A bug fix, and a new icon on another page",
					interpretation: "NOT_MET",
				},
				{
					key: "part_elsewhere",
					label: "One change, but a part is elsewhere",
					description: "A part that belongs to it is in another commit.",
					example: "A fix whose test comes two commits later",
					interpretation: "PARTLY_MET",
				},
				{
					key: "one",
					label: "One change, complete",
					description: "Everything in it serves one change, and nothing of it is missing.",
					example: "A function gets a new name in 50 files",
					interpretation: "MET",
				},
			],
		},
	],
} as const satisfies WorkflowData;
