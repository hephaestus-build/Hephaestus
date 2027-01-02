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
			question: "Can the author act on the comment?",
			expectation:
				"The comment names a problem, a change or an answerable question, and one can see why.",
			appliesWhen:
				"A person other than the author of the change wrote the comment, and it wants something: a change, an answer, or a look at a problem. A comment that only names a thing in the code, such as “null check”, also wants something, and the author has to guess what. An automatic message, an approval, thanks, an answer to somebody’s question and a report of what was done want nothing.",
			instructions:
				"Judge the comment, never the code and never whether the reviewer is right. The place that the comment points at counts as part of it. A problem needs no fix beside it, and a question that the author can answer needs no reason. A blunt comment can be clear, and a polite one can be unclear.",
			subject: "comment",
			responsible: { scope: "SUBJECT", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "leaves-useful-specific-review-comments" }],
			form: "RUBRIC",
			options: [
				{
					key: "only_wrong",
					label: "Only that something is wrong",
					description: "The author has to ask what is meant.",
					example: "This looks off.",
					interpretation: "NOT_MET",
				},
				{
					key: "change_no_reason",
					label: "A change, but not why",
					description: "One knows what to change, but not what it is good for.",
					example: "Move this to the service.",
					interpretation: "PARTLY_MET",
				},
				{
					key: "question",
					label: "A question one can answer",
					description: "The author knows what the reviewer wants to know.",
					example: "Can items be empty here?",
					interpretation: "MET",
				},
				{
					key: "problem",
					label: "What goes wrong",
					description: "One can see what goes wrong and when, or why the change is needed.",
					example: "Throws on an empty list.",
					interpretation: "MET",
				},
			],
		},
		{
			key: "comment-tone",
			question: "Does the comment talk about the code and not about the person?",
			expectation:
				"The comment speaks only about the code, and it gives no order without a reason.",
			appliesWhen:
				"A person other than the author of the change wrote the comment, and it asks something, asks for a change, names a problem or disagrees.",
			instructions:
				"Judge only how it is said, never whether it is right or clear. Short, direct and strong disagreement about the code is fine. A short order is fine when the code itself makes the reason plain, such as “typo: recieve” or “unused import, remove”. A word such as “just” or “obviously” decides nothing by itself. Do not guess what the person meant to do.",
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
					description: "It asks, suggests, gives a reason or says what it sees in the code.",
					example: "This throws when items is empty.",
					interpretation: "MET",
				},
			],
		},
		{
			key: "risk-looked-at",
			question: "Does the review say what was checked in the riskiest part?",
			expectation:
				"The review says what was checked in the riskiest part, or that someone else should check it.",
			appliesWhen:
				"The change could do harm or is hard to undo, such as a permission check, a payment or a change of stored data. It does not apply when an earlier review of the same person already said it.",
			instructions:
				"Name the riskiest part of the change first. Then read the text of the review and the comments of the same reviewer. Judge what they say, never whether the reviewer was right. A comment that says only that something is wrong does not say what was checked. Do not conclude that the reviewer did not look.",
			subject: "review",
			responsible: { scope: "SUBJECT", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "reviews-substantively-with-understanding" }],
			form: "CATEGORY",
			options: [
				{
					key: "names_it",
					label: "Says what was checked",
					description:
						"The review says what was checked there, or names a problem or asks a question about it.",
					example: "Checked that only owners can delete.",
					interpretation: "MET",
				},
				{
					key: "another_reader",
					label: "Asks for another reader",
					description: "The review says that someone else should check this part.",
					example: "I don’t know this payment code well. Can Kim look at it?",
					interpretation: "MET",
				},
				{
					key: "no_word",
					label: "Does not say what was checked",
					description: "The review says nothing about it, or only that something is wrong there.",
					example: "LGTM",
					interpretation: "NOT_MET",
				},
				{
					key: "other_parts",
					label: "Speaks only about other parts",
					description: "The review has comments, and all of them point at other parts.",
					example: "Two notes on names, and none on the changed permission check",
					interpretation: "NOT_MET",
				},
			],
		},
	],
} as const satisfies WorkflowData;
