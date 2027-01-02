import type { WorkflowData } from "#src/reviews/workflows/contract/checks.ts";

/** Looks, once the pull request is merged or closed, at what became of each request from a review. */
export default {
	name: "What became of requests",
	on: {
		item: "pull_request",
		events: ["merged", "closed"],
	},
	reads: [
		{ partType: "comment", required: true },
		{ partType: "commit", required: true },
		{ partType: "text", required: false },
		{ partType: "review", required: false },
		{ partType: "changed_file", required: false },
		{ relation: "mentions", required: false },
	],
	criteria: [
		{
			key: "request-answered",
			question: "What happened to the request?",
			expectation:
				"The author takes up the request, and its thread or its place shows what became of it or why not.",
			appliesWhen:
				"Another person or an automated review wrote the comment, and it wants something from the author. It is not marked as optional and nobody took it back. The pull request is merged or closed. “Could you” and “maybe” can be polite ways to ask. Praise, thanks and answers want nothing.",
			instructions:
				"Read the whole thread, then look at the same place in the later versions. One note for many comments counts for each of them, and so does a thread that the author resolved after a change. Judge whether the request was answered, never whether the answer was right.",
			subject: "comment",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "engaging-with-inline-review-comments" }],
			learning: ["defers-review-asks-into-tracked-work"],
			form: "CATEGORY",
			options: [
				{
					key: "done_there",
					label: "Done, one sees it there",
					description: "A later version changes that place as asked.",
					example: "The next commit loads the users in one query.",
					interpretation: "MET",
				},
				{
					key: "done_said",
					label: "Done elsewhere, and says so",
					description: "The change is in another place, and the author says where.",
					example: "Done in 4f2e9a1.",
					interpretation: "MET",
				},
				{
					key: "declined_reason",
					label: "Declined with a reason",
					description: "The author keeps it and says why.",
					example: "The list has five rows at most, and one query would need a new endpoint.",
					interpretation: "MET",
				},
				{
					key: "asked_back",
					label: "Asked back",
					description: "The author asks something that they need to know first.",
					example: "Do you mean the list or the detail page?",
					interpretation: "MET",
				},
				{
					key: "postponed",
					label: "Postponed",
					description: "The author says that it comes later.",
					example: "I opened #482 for it.",
					interpretation: "MET",
				},
				{
					key: "done_silent",
					label: "Done elsewhere, without a word",
					description: "The change is in another place, and nobody says so.",
					example: "The fix is in another file, and the thread is silent.",
					interpretation: "PARTLY_MET",
				},
				{
					key: "declined_no_reason",
					label: "Declined without a reason",
					description: "The author says no and not why.",
					example: "I’ll leave it.",
					interpretation: "PARTLY_MET",
				},
				{
					key: "no_answer",
					label: "No answer",
					description: "Nothing changed there, and nobody replied.",
					example: "Merged with the same lines and no reply.",
					interpretation: "NOT_MET",
				},
			],
		},
		{
			key: "postponed-request",
			question: "Where did the request go?",
			expectation: "An issue linked in the thread keeps the request, or both agreed to drop it.",
			appliesWhen:
				"The comment wants something from the author, and the thread says that it comes later or in another change. The pull request is merged or closed.",
			instructions:
				"Read the whole thread. A link or a number of an issue counts when that issue is about the request. If it cannot be opened, the question stays open.",
			subject: "comment",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "defers-review-asks-into-tracked-work" }],
			form: "CATEGORY",
			options: [
				{
					key: "issue_keeps_it",
					label: "An issue keeps it",
					description: "The thread names an issue that holds the request.",
					example: "I opened #482 to load them in pages, with your comment in it.",
					interpretation: "MET",
				},
				{
					key: "both_dropped",
					label: "Both dropped it",
					description: "The author and the reviewer say that it is not worth doing.",
					example: "Kim: Fine, let’s leave it.",
					interpretation: "MET",
				},
				{
					key: "only_promised",
					label: "Only a promise",
					description: "The thread says “later”, and nothing holds it.",
					example: "Right, will do later.",
					interpretation: "NOT_MET",
				},
			],
		},
	],
} as const satisfies WorkflowData;
