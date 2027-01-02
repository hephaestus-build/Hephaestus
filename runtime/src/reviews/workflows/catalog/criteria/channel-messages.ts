import type { WorkflowData } from "#src/reviews/workflows/contract/checks.ts";

/** Reads the messages of a thread once it is quiet. */
export default {
	name: "Messages in a channel",
	on: {
		item: "thread",
		events: ["settled"],
	},
	reads: [{ partType: "comment", required: true }],
	criteria: [
		{
			key: "question-answerable",
			question: "Can someone answer without asking back?",
			expectation: "The message asks something clear, and gives what one needs to answer it.",
			appliesWhen:
				"The person asks for help, a decision or information that they need. A rhetorical question, a greeting and a report that names what is missing do not count.",
			instructions:
				"Ask only for what this question needs. Background that the team shares need not be repeated. Messages that the same person sent right after it belong to the question.",
			subject: "comment",
			responsible: { scope: "SUBJECT", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "asks-answerable-questions" }],
			form: "RUBRIC",
			options: [
				{
					key: "unclear",
					label: "One must ask what it is about",
					description: "Nobody can tell what the person wants or what happened.",
					example: "The deploy is broken again. Any ideas?",
					interpretation: "NOT_MET",
				},
				{
					key: "detail_missing",
					label: "Clear, but a detail is missing",
					description: "One knows what the person wants, but needs one more fact to answer.",
					example: "Which setting controls the timeout of the deploy? It stops too early.",
					interpretation: "PARTLY_MET",
				},
				{
					key: "answerable",
					label: "One can answer",
					description: "The question and the facts for the answer are there.",
					example: "Is the demo at 10?",
					interpretation: "MET",
				},
			],
		},
		{
			key: "answer-usable",
			question: "Can the asker go on?",
			expectation: "The answer gives a next step, and the asker can take it without asking again.",
			appliesWhen:
				"The message answers a question that somebody asked in the thread. Thanks, side remarks and a reaction do not count.",
			instructions:
				"A hint that says it is a hint is a step. Never judge whether the answer is right.",
			subject: "comment",
			responsible: { scope: "SUBJECT", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "gives-actionable-answers" }],
			form: "RUBRIC",
			options: [
				{
					key: "no_step",
					label: "No step",
					description: "The asker knows no more about what to do than before.",
					example: "See the docs.",
					interpretation: "NOT_MET",
				},
				{
					key: "detail_missing",
					label: "A step, but a detail is missing",
					description: "One knows what to do, but not where or how, and has to ask again.",
					example: "Raise the timeout somewhere in the deploy settings.",
					interpretation: "PARTLY_MET",
				},
				{
					key: "way_to_help",
					label: "Who knows, or when help comes",
					description:
						"The answer names who knows, when help comes, or the one fact that is missing.",
					example: "I don’t know, but Ada set it up. Ask her.",
					interpretation: "MET",
				},
				{
					key: "can_go_on",
					label: "The answer or a step",
					description: "The asker knows what to do next.",
					example: "Raise timeout in deploy.yml to 20 minutes.",
					interpretation: "MET",
				},
			],
		},
		{
			key: "status-clear",
			question: "Does the team know where it stands?",
			expectation: "The update says where the work stands and, if it is stuck, what would help.",
			appliesWhen:
				"The message reports on the state of some work. A question for help that tells what went wrong does not count.",
			instructions:
				"Short is fine: “Still on it, no blockers” is complete for a team that knows the task. Never judge how fast the work goes.",
			subject: "comment",
			responsible: { scope: "SUBJECT", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "posts-clear-status-and-blocker-updates" }],
			form: "RUBRIC",
			options: [
				{
					key: "no_state",
					label: "Not where it stands",
					description: "One cannot tell whether the work is done, going on or stuck.",
					example: "Worked on the payment page.",
					interpretation: "NOT_MET",
				},
				{
					key: "help_missing",
					label: "Stuck, but not what would help",
					description: "One knows that it is stuck, but not what would clear it.",
					example: "Still stuck on the payment page.",
					interpretation: "PARTLY_MET",
				},
				{
					key: "clear",
					label: "Clear",
					description: "One knows where it stands and, if it is stuck, what would help.",
					example:
						"The payment page is blocked. I need the API key for the test account, and Maya has it.",
					interpretation: "MET",
				},
			],
		},
	],
} as const satisfies WorkflowData;
