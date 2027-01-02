import type { WorkflowData } from "#src/reviews/workflows/contract/checks.ts";

/** Looks at the change as a whole: whether it is one thing to review, and whom it reaches. */
export default {
	name: "Reach of a change",
	on: {
		item: "pull_request",
		events: ["opened", "ready_for_review", "new_version"],
	},
	reads: [
		{ partType: "changed_file", required: true },
		{ partType: "text", required: true },
		{ relation: "closes", required: false },
		{ relation: "mentions", required: false },
	],
	criteria: [
		{
			key: "one-concern",
			question: "Is it one thing to review?",
			expectation:
				"The change has one topic, and no part of it would be easier to review on its own.",
			instructions:
				"Ask what the change is for and whether every part serves that. Neither the number of files nor the number of lines decides: a rename in 40 files is one topic. A correction of a few lines on the way does not count. Code and its tests, texts and documents belong together. When the change is read in several parts, collect what each part shows and answer at the end, because the places can lie in different parts.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "scope-one-reviewable-change" }],
			form: "RUBRIC",
			options: [
				{
					key: "several",
					label: "Several topics",
					description: "Two or more parts have nothing to do with each other.",
					example: "A sign-in check, a cache for user data and a retry for failed requests",
					interpretation: "NOT_MET",
				},
				{
					key: "part_alone",
					label: "One topic, with a part that could stand alone",
					description:
						"All of it serves one topic, but a part would be easier to read as its own change.",
					example: "Code moves to another folder and gets new behavior at the same time",
					interpretation: "PARTLY_MET",
				},
				{
					key: "one",
					label: "One topic",
					description: "Every part is needed for the same thing, and none would be easier alone.",
					example: "A function is renamed in 40 files",
					interpretation: "MET",
				},
			],
		},
		{
			key: "decision-reason",
			question: "Does it say what led to the decision?",
			expectation:
				"The text or a decision record says which need, limit or cost led to the decision.",
			appliesWhen:
				"The change decides something that others build on and that takes real work to undo, such as how data is stored, what others can call or how people sign in.",
			instructions:
				"Name the decision first. With several, take the one about which the least is said. Then look for its reason in the text and in the documents of the change. A reason is a need, a limit or a cost. A sentence that only praises the choice gives none.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "records-significant-decisions-with-rationale" }],
			form: "RUBRIC",
			options: [
				{
					key: "nothing",
					label: "Nothing about it",
					description: "Neither the text nor a record mentions the decision.",
					example: "Various improvements",
					interpretation: "NOT_MET",
				},
				{
					key: "what_only",
					label: "Only what was done",
					description: "One reads what was chosen, but not what led to it.",
					example: "Add EventQueue. Orders are now sent through it.",
					interpretation: "NOT_MET",
				},
				{
					key: "reason",
					label: "What led to it",
					description: "A need, a limit or a cost is named that a later reader can check again.",
					example: "When the email service was slow, customers waited at the checkout.",
					interpretation: "MET",
				},
			],
		},
		{
			key: "consumer-told",
			question: "Do the people who rely on it learn what to do?",
			expectation: "The place where its users look says what moved, and what they have to do.",
			appliesWhen:
				"Somebody outside this change can notice it: another team, another program or people with a script. It does not apply when the same change updates every caller, or when it only adds something new.",
			instructions:
				"Endpoints, file formats, settings, error codes and defaults are promises as well. Look where its users look, such as the changelog or the reference. If the change does not touch that place, open it before you say that nothing is there. If the project writes these from its pull requests, the text of the pull request is that place.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "documents-public-api-and-behaviour-changes" }],
			form: "RUBRIC",
			options: [
				{
					key: "nothing",
					label: "Nothing there",
					description: "The place where users look does not mention it.",
					example: "A field has a new name, and the changelog is silent.",
					interpretation: "NOT_MET",
				},
				{
					key: "something_changed",
					label: "Only that something changed",
					description: "Users read that there is a change, but not what moved.",
					example: "Improved the user API",
					interpretation: "NOT_MET",
				},
				{
					key: "what_moved",
					label: "What moved, not what to do",
					description: "The field, route or default is named, but not what users have to do now.",
					example: "getUser was removed.",
					interpretation: "PARTLY_MET",
				},
				{
					key: "both",
					label: "Both",
					description: "One reads what moved and what to do now, or that there is nothing to do.",
					example: "Replace getUser(id) with await fetchUser(id).",
					interpretation: "MET",
				},
			],
		},
		{
			key: "document-agrees",
			question: "Do the documents still say what the code does?",
			expectation: "Every page about the changed behavior is right again, or its owner was told.",
			appliesWhen:
				"A document that was read for this Review describes behavior that the change alters.",
			instructions:
				"Look at the documents in the change, at those that the pull request or its issue links, and at those that you find by the old name or value. Quote the sentence that is wrong now. Do not conclude from a document that you could not read.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "change-keeps-linked-docs-consistent" }],
			form: "DECISION",
			options: [
				{
					key: "not_met",
					label: "Not met",
					description: "A page still describes the old way, and nobody was told.",
					example: "The page says 3 retries, and the code now does 5.",
					interpretation: "NOT_MET",
				},
				{
					key: "met",
					label: "Met",
					description:
						"The pages are right again, or the text says whose page still needs the change and that they know.",
					example: "The page “Uploads” in the wiki now says 5 as well.",
					interpretation: "MET",
				},
			],
		},
		{
			key: "generated-files-justified",
			question: "Does each generated file belong in the repository?",
			expectation: "Every generated file in the change is one that the project tracks on purpose.",
			appliesWhen:
				"The change adds or alters a file that a tool made, such as a build, a log, a report, a lockfile or a generated client.",
			instructions:
				"A lockfile belongs there. For other files, look for a sign that the project wants them: a note on how to make them again, a header, or a rule in the repository. A file of somebody’s own editor or computer never belongs there.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "excludes-generated-and-build-artifacts" }],
			form: "DECISION",
			options: [
				{
					key: "not_met",
					label: "Not met",
					description:
						"At least one file can be made again, and nothing shows that the project wants it.",
					example: "dist/cart.min.js, built from src/cart.ts",
					interpretation: "NOT_MET",
				},
				{
					key: "met",
					label: "Met",
					description: "Each of them is there on purpose.",
					example: "A lockfile, and a generated client with the command that makes it",
					interpretation: "MET",
				},
			],
		},
	],
} as const satisfies WorkflowData;
