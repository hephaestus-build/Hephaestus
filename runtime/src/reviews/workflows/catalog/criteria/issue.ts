import type { WorkflowData } from "#src/reviews/workflows/contract/checks.ts";

/** Asks whether someone else can pick up the issue, finish it and tell that it is done. */
export default {
	name: "Issue",
	on: {
		item: "issue",
		events: ["opened", "new_version"],
	},
	reads: [
		{ partType: "text", required: true },
		{ partType: "comment", required: false },
		{ relation: "mentions", required: false },
		{ relation: "parent", required: false },
	],
	criteria: [
		{
			key: "can-start",
			question: "Can someone start with the issue alone?",
			expectation: "The issue says what is wrong or wanted, and enough to start without asking.",
			appliesWhen:
				"The issue asks somebody to fix or build something. A question or an open discussion does not count.",
			instructions:
				"For a bug, one needs what happens, what was expected and a way to find it: steps, the exact error or a stack trace. For a wish, one needs who wants what. Ask only for what this issue needs. A missing solution is no gap.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "issue-states-an-actionable-problem" }],
			form: "RUBRIC",
			options: [
				{
					key: "unclear",
					label: "One must ask what is meant",
					description: "One cannot tell what is wrong or wanted.",
					example: "Upload broken. It doesn’t work.",
					interpretation: "NOT_MET",
				},
				{
					key: "detail_missing",
					label: "Clear, but a detail is missing",
					description:
						"One knows what is wrong or wanted, but has to ask for something before the work begins.",
					example: "Uploading a file shows a server error, and not which file.",
					interpretation: "PARTLY_MET",
				},
				{
					key: "can_start",
					label: "One can start",
					description: "Everything is there that one needs to begin.",
					example: "A file with 0 bytes shows “500 Internal Server Error”. I expected a message.",
					interpretation: "MET",
				},
			],
		},
		{
			key: "issue-one-concern",
			question: "Is it one result?",
			expectation: "Everything in the issue serves one result.",
			appliesWhen:
				"Somebody will work on the issue. An overview that links smaller issues does not count.",
			instructions:
				"Finish the sentence “We can close this issue when …”. Steps toward one result belong together, also as a list. Independent things joined by “and” do not.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "issue-scoped-to-single-concern" }],
			form: "RUBRIC",
			options: [
				{
					key: "several",
					label: "Several results",
					description: "It asks for two or more things that end apart.",
					example: "Add a CSV export. Also, the date picker starts on the wrong day.",
					interpretation: "NOT_MET",
				},
				{
					key: "with_an_extra",
					label: "One result and an unrelated extra",
					description:
						"Next to the main result there is a small thing that has nothing to do with it.",
					example: "A CSV export, and a typo on the start page",
					interpretation: "NOT_MET",
				},
				{
					key: "one",
					label: "One result",
					description: "Everything in it is needed for the same result.",
					example: "Create, rename and delete a folder",
					interpretation: "MET",
				},
			],
		},
		{
			key: "outcome-checkable",
			question: "Can anyone tell when it is done?",
			expectation: "The issue says what will be true at the end, and every point has a yes or no.",
			appliesWhen:
				"Somebody is going to do the work. A question, a discussion and a rough idea need no finish line yet.",
			instructions:
				"Two people should agree on whether it is done. For a bug, what should happen instead is enough. “Faster” needs a number and a place to measure it. When the work is to find something out, the result can be an answer.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "issue-has-checkable-outcome" }],
			form: "RUBRIC",
			options: [
				{
					key: "no_result",
					label: "No result to check",
					description: "One cannot say what will be true when the work is done.",
					example: "The export is confusing and should be improved.",
					interpretation: "NOT_MET",
				},
				{
					key: "some_open",
					label: "A result, but a point stays open",
					description:
						"One knows what will be true, but at least one point has no clear yes or no.",
					example: "The download is a CSV with one row for each result, and looks good.",
					interpretation: "PARTLY_MET",
				},
				{
					key: "checkable",
					label: "Each point can be checked",
					description: "Each point is true or not when one looks.",
					example: "With no results, the page says so and offers no download.",
					interpretation: "MET",
				},
			],
		},
		{
			key: "context-linked",
			question: "Can one find what it builds on?",
			expectation: "The issue links or holds what it builds on, and says what that decides here.",
			appliesWhen:
				"The issue builds on something that was decided, drawn or said elsewhere, such as “as discussed” or “like in the design”.",
			instructions:
				"Find each such place. It counts when the issue links it or when the decision itself is written in the issue. More links do not make it better.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "issue-points-to-relevant-context" }],
			form: "RUBRIC",
			options: [
				{
					key: "mention_only",
					label: "Only a mention",
					description: "The issue points to something, and one cannot get there.",
					example: "Per the agreed plan",
					interpretation: "NOT_MET",
				},
				{
					key: "link_only",
					label: "A link, but not what it decides",
					description: "One can get there, but has to find out what matters here.",
					example: "See the rollout plan (linked).",
					interpretation: "PARTLY_MET",
				},
				{
					key: "both",
					label: "One knows what it decides here",
					description:
						"The part that matters is in the issue, with a link if there is a place to link.",
					example:
						"Rollout plan, section “Groups” (linked): 5% of customers in Austria, for one week.",
					interpretation: "MET",
				},
			],
		},
		{
			key: "parts-trackable",
			question: "Can one see how far it is?",
			expectation: "The work is split into items, and each can be finished and shown on its own.",
			appliesWhen: "The work takes more than a few days or more than one person.",
			instructions:
				"Linked smaller issues and a checklist in the text both count. An item such as “find out how” is fine when the parts are not known yet.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "breaks-large-work-into-trackable-subtasks" }],
			form: "RUBRIC",
			options: [
				{
					key: "one_block",
					label: "One block",
					description: "The issue names large work and no parts.",
					example: "We need reports with the schema, the endpoint, the page, export and email.",
					interpretation: "NOT_MET",
				},
				{
					key: "nothing_to_show",
					label: "Items, but some show nothing",
					description:
						"There are items, but when some are done nobody can use or see anything new.",
					example: "A checklist with “Schema”, “Endpoint” and “Page”",
					interpretation: "PARTLY_MET",
				},
				{
					key: "each_shows",
					label: "Each item shows something",
					description: "When an item is done, somebody can see or use its result.",
					example: "Members can choose the month",
					interpretation: "MET",
				},
			],
		},
	],
} as const satisfies WorkflowData;
