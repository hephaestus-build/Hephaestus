import type { ReactElement } from "react";

import { Item, ItemActions, ItemContent, ItemGroup, ItemTitle } from "@/components/ui/item";

import type { CompetencyEvidence } from "./CompetencyList";
import type { EntryRef } from "./learning-entry";
import type { LearningEntryView } from "./LearningEntryLevel";
import {
	type CountedQuestion,
	countedQuestion,
	type OwnQuestion,
	type Reader,
} from "./question-status";

/** The links of a story lead nowhere: a route gives the real ones. */
export const storyLink = (key: string): ReactElement => <a href={`#${key}`} />;

export const storyReader: Reader = { workspace: "acme", account: "ada" };

export const oneConcern: OwnQuestion = {
	key: "one-concern",
	question: "Does the pull request keep to one concern?",
	status: "NEEDS_ATTENTION",
	change: "IMPROVING",
};
export const saysWhy: OwnQuestion = {
	key: "says-why",
	question: "Does the description say what changed and why?",
	status: "MIXED",
};
export const linkedIssue: OwnQuestion = {
	key: "linked-issue",
	question: "Is the pull request linked to its issue?",
	status: "GOING_WELL",
};
export const oneSitting: OwnQuestion = {
	key: "one-sitting",
	question: "Can a reviewer read the change in one sitting?",
	status: "GOING_WELL",
	change: "DECLINING",
};
export const commitSubjects: OwnQuestion = {
	key: "commit-subjects",
	question: "Does each commit subject say what the commit does?",
	status: "NOT_ENOUGH_YET",
};
const testsCoverChange: OwnQuestion = {
	key: "tests-cover-change",
	question: "Do the tests cover the behavior that changed?",
	status: "GOING_WELL",
};
const testFailsWithoutChange: OwnQuestion = {
	key: "test-fails-without-change",
	question: "Does each new test fail without the change?",
	status: "MIXED",
	change: "IMPROVING",
};
const threadsAnswered: OwnQuestion = {
	key: "threads-answered",
	question: "Is each review thread answered before the merge?",
	status: "NOT_ENOUGH_YET",
};
export const clearComments: OwnQuestion = {
	key: "clear-comments",
	question: "How clear is each review comment about what to change and why?",
	status: "GOING_WELL",
};

export const packagingQuestions = [oneConcern, saysWhy, linkedIssue, oneSitting, commitSubjects];

export const competencies: CompetencyEvidence<OwnQuestion>[] = [
	{
		key: "packaging-work-for-review",
		name: "Packaging work for review",
		summary: "Hand over a change that a reviewer can read, place and decide on.",
		icon: null,
		color: "blue",
		questions: packagingQuestions,
	},
	{
		key: "testing-your-changes",
		name: "Testing your changes",
		summary: "Show that the change does what it says, and that it keeps doing it.",
		icon: null,
		color: "emerald",
		questions: [testsCoverChange, testFailsWithoutChange],
	},
	{
		key: "acting-on-review-feedback",
		name: "Acting on review feedback",
		summary: "Answer what reviewers ask, and close each thread with a change or a reason.",
		icon: null,
		color: "violet",
		questions: [threadsAnswered, oneConcern],
	},
	{
		key: "inviting-different-views",
		name: "Inviting different views",
		summary: "Ask for the opinion that is missing before the team decides.",
		icon: null,
		color: "amber",
		questions: [],
	},
];

/** How many Checks of everyone answered each question. */
const CHECKS_OF_EVERYONE: Record<string, number> = {
	"one-concern": 72,
	"says-why": 72,
	"linked-issue": 68,
	"one-sitting": 63,
	"commit-subjects": 22,
	"tests-cover-change": 54,
	"test-fails-without-change": 41,
	"threads-answered": 27,
	"clear-comments": 126,
};

/** What the page shows for everyone: the same questions with counts of Checks and no status. */
export const forEveryone = (questions: readonly OwnQuestion[]): CountedQuestion[] =>
	questions.map(({ key, question }) =>
		countedQuestion({ key, question, checks: CHECKS_OF_EVERYONE[key] ?? 0 }),
	);

export const competenciesOfEveryone: CompetencyEvidence<CountedQuestion>[] = competencies.map(
	(competency) => ({ ...competency, questions: forEveryone(competency.questions) }),
);

const packagingRef: EntryRef = {
	key: "packaging-work-for-review",
	kind: "COMPETENCY",
	name: "Packaging work for review",
};

export const packaging: LearningEntryView = {
	...packagingRef,
	summary: "Hand over a change that a reviewer can read, place and decide on.",
	icon: null,
	color: "blue",
	archived: false,
	material: [
		{ key: "scope-the-change", kind: "PRACTICE", name: "Scope the change to one concern" },
		{ key: "describe-the-change", kind: "PRACTICE", name: "Describe what changed and why" },
		{ key: "team-review-guideline", kind: "GUIDELINE", name: "How we review in this team" },
	],
	competencies: [],
};

export const scopeTheChange: LearningEntryView = {
	key: "scope-the-change",
	kind: "PRACTICE",
	name: "Scope the change to one concern",
	summary: "One pull request does one thing, so that a reviewer follows one intention.",
	icon: null,
	color: null,
	archived: false,
	material: [],
	competencies: [
		packagingRef,
		{ key: "acting-on-review-feedback", kind: "COMPETENCY", name: "Acting on review feedback" },
	],
};

const CHECKS = [
	{ work: "Cache the workspace member lookup #1423", answer: "Two concerns", day: "30 December" },
	{ work: "Retry the webhook delivery #1398", answer: "One concern", day: "21 December" },
	{ work: "Rename the sync scheduler #1377", answer: "One concern", day: "12 December" },
];

/** Stands for the rows of Checks, which Reviews own. A route renders the real part here. */
export function ExampleChecks({ questionKey }: { questionKey: string }) {
	return (
		<ItemGroup variant="outline" render={<ul aria-label={`Checks: ${questionKey}`} />}>
			{CHECKS.map(({ work, answer, day }) => (
				<Item key={work} render={<li />} variant="row" size="sm">
					<ItemContent>
						<ItemTitle>{work}</ItemTitle>
					</ItemContent>
					<ItemActions>
						<span className="text-xs text-muted-foreground">
							{answer} · {day}
						</span>
					</ItemActions>
				</Item>
			))}
		</ItemGroup>
	);
}

const FINDINGS = [
	"The fix for the retry loop travels with a rename of its module.",
	"The description names the files and not the problem.",
];

/** Stands for the list of Findings, which Reviews own. A route renders the real part here. */
export const exampleFindings = {
	count: FINDINGS.length,
	list: (
		<ItemGroup variant="outline" render={<ul aria-label="Findings" />}>
			{FINDINGS.map((claim) => (
				<Item key={claim} render={<li />} variant="row" size="sm">
					<ItemContent>
						<ItemTitle>{claim}</ItemTitle>
					</ItemContent>
				</Item>
			))}
		</ItemGroup>
	),
};

export const noFindings = { count: 0, list: null };
