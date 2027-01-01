import type { WorkflowData } from "#src/reviews/workflows/contract/checks.ts";

/** Checks how reviewers comment on a change. Its answers need no code, so it runs with the standard method. */
export default {
	name: "Review comments",
	on: {
		item: "pull_request",
		events: ["new_version", "review_submitted", "merged", "closed"],
	},
	reads: [
		{ partType: "comment", required: true },
		{ partType: "text", required: false },
		{ partType: "review", required: false },
		{ partType: "changed_file", required: false },
	],
	criteria: [
		{
			key: "comment-clarity",
			question: "Does the comment say what to change and why?",
			expectation:
				"The comment says what is wrong or what to change, or asks a question that the author can answer.",
			appliesWhen:
				"A person other than the author of the change wrote the comment, and it wants something: a change, an answer, or a look at a problem. A comment that only names a thing in the code, such as “null check”, also wants something, and the author has to guess what. An automatic message, an approval, thanks, an answer to somebody’s question and a report of what was done want nothing.",
			instructions:
				"Judge the comment, never the code and never whether the reviewer is right. The place that the comment points at counts as part of it. A question that the author can answer is as clear as an instruction. A blunt comment can be clear, and a polite one can be unclear.",
			subject: "comment",
			responsible: { scope: "SUBJECT", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "leaves-useful-specific-review-comments" }],
			form: "RUBRIC",
			options: [
				{
					key: "unclear",
					label: "Unclear",
					description: "Neither is there, so the author has to ask.",
					example: "Fix this.",
					interpretation: "NOT_MET",
				},
				{
					key: "partly_clear",
					label: "One of the two",
					description:
						"One of the two is there: what to change without a reason, or a problem without anything to do about it.",
					example: "Move this to the service.",
					interpretation: "MET",
				},
				{
					key: "clear",
					label: "Clear",
					description:
						"The author can tell what to change or answer, and the comment says why or names what goes wrong.",
					example: "Throws on an empty list, return early.",
					interpretation: "MET",
				},
			],
		},
		{
			key: "comment-tone",
			question: "Does the comment talk about the code and not about the person?",
			expectation: "The comment is about the code, and it asks, suggests or gives a reason.",
			appliesWhen:
				"A person other than the author of the change wrote the comment, and it asks for a change, names a problem or disagrees.",
			instructions:
				"Judge only how it is said, never whether it is right or clear. Short, direct and strong disagreement about the code is fine. A word such as “just” or “obviously” decides nothing by itself. Do not guess what the person meant to do.",
			subject: "comment",
			responsible: { scope: "SUBJECT", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "reviews-respectfully-asks-rather-than-demands" }],
			form: "RUBRIC",
			options: [
				{
					key: "about_the_person",
					label: "About the person",
					description: "It belittles, mocks or blames the author.",
					example: "Did you even test this?",
					interpretation: "NOT_MET",
				},
				{
					key: "order",
					label: "A bare order",
					description:
						"It tells the author what to do, without a reason and without leaving a choice.",
					example: "Change this.",
					interpretation: "PARTLY_MET",
				},
				{
					key: "about_the_code",
					label: "About the code",
					description:
						"It speaks about the code, as a question, a suggestion or a statement with a reason.",
					example: "This throws when items is empty.",
					interpretation: "MET",
				},
			],
		},
		{
			key: "risk-looked-at",
			question: "Does the review say what was checked?",
			expectation: "Where a reason is owed, the review names what was checked.",
			appliesWhen:
				"Somebody asked this reviewer to look at something or to explain the decision, or a written review rule asks for a reason. A large or a risky change alone asks for no reason.",
			instructions:
				"Read the text of the review and the comments of the same reviewer. Judge what they say, never whether the reviewer was right.",
			subject: "review",
			responsible: { scope: "SUBJECT", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "reviews-substantively-with-understanding" }],
			form: "CATEGORY",
			options: [
				{
					key: "names_it",
					label: "Names what was checked",
					description:
						"The review names what was checked and what was found, or asks a real question about it.",
					example: "Checked that only owners can delete.",
					interpretation: "MET",
				},
				{
					key: "only_claimed",
					label: "Only says it was checked",
					description: "The review says that it was checked, and not what.",
					example: "Looked at it, all good.",
					interpretation: "NOT_MET",
				},
				{
					key: "no_word",
					label: "No word about it",
					description: "The review says nothing about what was asked.",
					example: "LGTM",
					interpretation: "NOT_MET",
				},
			],
		},
	],
} as const satisfies WorkflowData;
