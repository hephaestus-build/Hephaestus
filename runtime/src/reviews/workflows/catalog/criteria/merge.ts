import type { WorkflowData } from "#src/reviews/workflows/contract/checks.ts";

/** Looks once, after the merge, at what stood when the pull request was merged. */
export default {
	name: "Merge",
	on: {
		item: "pull_request",
		events: ["merged"],
	},
	reads: [
		{ partType: "text", required: true },
		{ partType: "review", required: true },
		{ partType: "comment", required: true },
		{ partType: "commit", required: true },
		{ relation: "contained_in", required: false },
	],
	criteria: [
		{
			key: "approval-at-merge",
			question: "Did another person approve what was merged?",
			expectation:
				"The approval of another person stood at the merge, and only details came after it.",
			appliesWhen:
				"The pull request was merged, and another person works on the project. It does not apply to a repair that could not wait.",
			instructions:
				"Take the last decision of each reviewer before the merge. An approval by the author does not count. Compare the approved version with the merged one, and leave out commits that only merge the target branch. A detail is a typo, a name or a comment. A reviewer of this pull request shows that another person works on the project, and so does a second author in the last 90 days. If you see neither, or if the approved version is not known, the question stays open. That says nothing about the person who merged.",
			responsible: { scope: "ITEM", role: "merged_by" },
			basis: [{ kind: "PRACTICE", practice: "merges-only-after-approval" }],
			form: "CATEGORY",
			options: [
				{
					key: "stood",
					label: "Approved what was merged",
					description: "Another person approved it, and nothing or only a detail came after that.",
					example: "Approved, then a typo was corrected.",
					interpretation: "MET",
				},
				{
					key: "more_came_after",
					label: "Approved, but more came after",
					description: "The approval stood, but work that the reviewer did not see came after it.",
					example: "Approved, then “Also move the payment code”.",
					interpretation: "PARTLY_MET",
				},
				{
					key: "last_word_no",
					label: "The last word was no approval",
					description: "The last decision of a reviewer before the merge was not an approval.",
					example: "Approved on Monday, changes requested on Tuesday, merged on Wednesday.",
					interpretation: "NOT_MET",
				},
				{
					key: "no_decision",
					label: "No decision by another person",
					description: "No other person had approved or asked for changes before the merge.",
					example: "Opened and merged by the same person within a minute.",
					interpretation: "NOT_MET",
				},
			],
		},
		{
			key: "hold-at-merge",
			question: "Was every request to wait settled?",
			expectation: "Everybody who asked to wait had agreed before the merge.",
			appliesWhen:
				"The pull request was merged, and somebody had requested changes or written that it should not be merged yet. It does not apply to a repair that could not wait.",
			instructions:
				"Look for requested changes and for words such as “don’t merge yet”. Only the person who asked can settle it: with an approval, with a word, or by taking the request back. A time that has passed settles “not before Friday”. An approval by somebody else does not.",
			responsible: { scope: "ITEM", role: "merged_by" },
			basis: [{ kind: "PRACTICE", practice: "merged-past-unresolved-review-threads" }],
			form: "DECISION",
			options: [
				{
					key: "not_met",
					label: "Not met",
					description: "Somebody’s request to wait still stood at the merge.",
					example: "Kim had requested changes and did not look again.",
					interpretation: "NOT_MET",
				},
				{
					key: "met",
					label: "Met",
					description: "Each of them had agreed, or what they waited for had happened.",
					example: "Kim looked again and approved.",
					interpretation: "MET",
				},
			],
		},
		{
			key: "open-threads-at-merge",
			question: "How many review threads were open?",
			instructions:
				"Count the review threads that nobody had resolved at the time of the merge. The total is the number of all review threads. The number is for the reader of this Review: an optional idea may stay open.",
			basis: [{ kind: "PRACTICE", practice: "merged-past-unresolved-review-threads" }],
			form: "MEASUREMENT",
			unit: "threads",
		},
	],
} as const satisfies WorkflowData;
