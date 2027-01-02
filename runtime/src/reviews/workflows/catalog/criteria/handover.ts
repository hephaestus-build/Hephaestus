import type { WorkflowData } from "#src/reviews/workflows/contract/checks.ts";

/** Checks whether a pull request tells its reviewer what it is about. A draft may be unfinished, so nothing applies to it. */
export default {
	name: "Handover of a pull request",
	on: {
		item: "pull_request",
		events: ["opened", "ready_for_review", "edited"],
	},
	reads: [
		{ partType: "text", required: true },
		{ partType: "commit", required: true },
		{ relation: "closes", required: true },
		{ relation: "mentions", required: false },
		{ relation: "contained_in", required: false },
	],
	criteria: [
		{
			key: "what-changed",
			question: "Does the title or text say what the change does?",
			expectation: "The title or the text says what the change does.",
			appliesWhen: "The pull request is not a draft.",
			instructions:
				"Read the title and the text together. One clear title is enough for a small change. Judge the words, never whether the change is good.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "describe-what-and-why" }],
			form: "RUBRIC",
			options: [
				{
					key: "no_content",
					label: "Nothing about the change",
					description: "Neither the title nor the text says anything about the change.",
					example: "Update",
					interpretation: "NOT_MET",
				},
				{
					key: "area_only",
					label: "Only the area",
					description:
						"One learns which part of the product it touches, but not what happens there.",
					example: "Update dashboard",
					interpretation: "NOT_MET",
				},
				{
					key: "concrete",
					label: "The concrete change",
					description: "One can say what is different afterwards, before one opens the code.",
					example: "Cache user lookups on the dashboard",
					interpretation: "MET",
				},
			],
		},
		{
			key: "why-it-changes",
			question: "Does it say why the whole change exists?",
			expectation: "The title or the text gives the problem or the goal behind the whole change.",
			appliesWhen: "The pull request is not a draft.",
			instructions:
				"Look for a problem, a goal or a limit behind the change as a whole. A reason for one choice inside it is not that. A title such as “Fix a typo in the sign-in text” makes the reason plain.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "describe-what-and-why" }],
			form: "RUBRIC",
			options: [
				{
					key: "none",
					label: "No reason",
					description: "Nobody can tell from the title and the text why the change was made.",
					example: "Added a cache and changed UserService.",
					interpretation: "NOT_MET",
				},
				{
					key: "one_detail",
					label: "A reason for a detail only",
					description:
						"The text explains one choice inside the change, but not why the change exists.",
					example: "I used a map here because it is faster.",
					interpretation: "NOT_MET",
				},
				{
					key: "only_in_issue",
					label: "Only in the linked issue",
					description: "The linked issue gives the reason, and the text repeats nothing of it.",
					example: "Closes #12",
					interpretation: "NOT_MET",
				},
				{
					key: "whole_change",
					label: "The reason for the change",
					description:
						"The text names the problem, the goal or the limit, or the title makes it plain.",
					example:
						"The dashboard loads every user again each time it draws, so it stalls for big teams.",
					interpretation: "MET",
				},
			],
		},
		{
			key: "verification",
			question: "Can a reviewer see that it works?",
			expectation: "The text says what one sees when the change works, and how to get there.",
			appliesWhen: "The pull request is not a draft, and it does more than correct wording.",
			instructions:
				"One sentence can hold both, such as “The settings page now has a switch for dark mode”. A named test or command is a place to start, and its result is what one sees. If nothing should look different, it is enough to say so and to name what shows it.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "states-how-to-verify-the-change" }],
			form: "RUBRIC",
			options: [
				{
					key: "no_effect",
					label: "Not what one sees",
					description: "The text does not say what is there when the change works.",
					example: "Fixed the login flow. Tested locally.",
					interpretation: "NOT_MET",
				},
				{
					key: "effect_only",
					label: "What one sees, not how to get there",
					description:
						"The text names the effect, but a reviewer has to find out where or how to see it.",
					example: "Wrong passwords now get their own message in all flows that need it.",
					interpretation: "PARTLY_MET",
				},
				{
					key: "both",
					label: "Both",
					description:
						"A reviewer knows where to start, what to do if it is not obvious, and what they will see.",
					example:
						"Open the login page and enter a wrong password. The form now says that the password is wrong.",
					interpretation: "MET",
				},
			],
		},
		{
			key: "presented-as-ready",
			question: "Is it free of signs that it is unfinished?",
			expectation: "Nothing in the title or the text says that the change is still unfinished.",
			appliesWhen: "The pull request is not a draft.",
			instructions:
				"Work that the author left out on purpose and placed elsewhere is no sign of an unfinished change. Neither is a wish about the time of the merge, such as “Don’t merge before Friday”. An open box in a checklist of a template counts only when it names work of this change.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "ready-and-traceable-handoff" }],
			form: "DECISION",
			options: [
				{
					key: "not_met",
					label: "Not met",
					description: "The title or the text says that something of this change is still missing.",
					example: "WIP: timeout. TODO: handle the case without a network.",
					interpretation: "NOT_MET",
				},
				{
					key: "met",
					label: "Met",
					description: "Nothing says that it is unfinished, or what is left out has its own place.",
					example: "Retrying after a timeout is not part of this change. It’s in #482.",
					interpretation: "MET",
				},
			],
		},
		{
			key: "issue-link",
			question: "Does it name the issue that it implements?",
			expectation: "The pull request names the issue that it implements.",
			appliesWhen:
				"The pull request is not a draft, the project plans its work in issues, and the change is more than a small fix. It is no release, no update by a bot, no revert and no merge of long-lived branches.",
			instructions:
				"Look at the title, the text, the name of the branch, the commits and the linked issues. Compare what the issue asks with what the change does. An issue from the last 90 days shows that the project plans its work in issues. If you see none, or if a reference cannot be opened, the question stays open. That says nothing about the author.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "links-the-change-to-its-issue" }],
			form: "CATEGORY",
			options: [
				{
					key: "names_it",
					label: "Names it",
					description: "One can get from the pull request to the issue that asks for this change.",
					example: "Part of #12. Resetting a password comes next.",
					interpretation: "MET",
				},
				{
					key: "other_issue",
					label: "Names only another issue",
					description: "The issue that it names is about other work.",
					example: "“See #3”, and #3 is about the release plan.",
					interpretation: "NOT_MET",
				},
				{
					key: "names_none",
					label: "Names none",
					description: "No issue is named anywhere in the pull request.",
					example: "Add login",
					interpretation: "NOT_MET",
				},
			],
		},
		{
			key: "issue-before-work",
			question: "Was the issue there before the first commit?",
			expectation: "The issue was opened before the first commit of the change.",
			appliesWhen:
				"The pull request is not a draft, it names the issue that it implements, and the change is more than a small fix. Nothing says that the author tried something first to understand the problem.",
			instructions:
				"Compare the time at which the issue was opened with the time at which the first commit of the change was written. With several issues, take the earliest one that asks for this change.",
			responsible: { scope: "ITEM", role: "author" },
			basis: [{ kind: "PRACTICE", practice: "plans-the-work-in-an-issue-first" }],
			form: "DECISION",
			options: [
				{
					key: "not_met",
					label: "Not met",
					description: "The first commit is older than the issue.",
					example: "First commit on 3 November, issue on 5 November.",
					interpretation: "NOT_MET",
				},
				{
					key: "met",
					label: "Met",
					description: "The issue is older than the first commit.",
					example: "Issue on 3 November, first commit on 5 November.",
					interpretation: "MET",
				},
			],
		},
	],
} as const satisfies WorkflowData;
