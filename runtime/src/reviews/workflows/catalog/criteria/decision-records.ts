import type { WorkflowData } from "#src/reviews/workflows/contract/checks.ts";

/** Reads a decision that somebody wrote down in a document. */
export default {
	name: "Decision records",
	on: {
		item: "document",
		events: ["published", "new_version"],
	},
	reads: [{ partType: "text", required: true }],
	criteria: [
		{
			key: "alternatives-weighed",
			question: "Does it say why the other options lost?",
			expectation:
				"The record says what spoke against every other real option, or what left only one.",
			appliesWhen:
				"The document records a decision. A guide, a plan without a choice and meeting notes do not count.",
			instructions:
				"Find the decision first, then each option that was not taken. “Change nothing” can be one. Do not think of options that the record could have named. Praise of the winner is no reason against the others.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "published-decisions-name-the-alternatives" }],
			form: "RUBRIC",
			options: [
				{
					key: "choice_only",
					label: "Only the choice",
					description: "The record names what was chosen and no other option.",
					example: "We use Postgres. It’s fast, reliable and well known.",
					interpretation: "NOT_MET",
				},
				{
					key: "by_name_only",
					label: "An option by name only",
					description: "At least one other option is named without what spoke against it.",
					example: "We also considered SQLite.",
					interpretation: "NOT_MET",
				},
				{
					key: "only_one_left",
					label: "What left only one",
					description: "The record says which limit ruled out everything else.",
					example: "Only one provider stores the data in the EU, and we need that.",
					interpretation: "MET",
				},
				{
					key: "weighed",
					label: "A reason against each",
					description: "For each option it names, one reads what spoke against it.",
					example: "SQLite allows one writer at a time, and our imports write in parallel.",
					interpretation: "MET",
				},
			],
		},
	],
} as const satisfies WorkflowData;
