import { Item, ItemActions, ItemContent, ItemGroup, ItemTitle } from "@/components/ui/item";

import type { CompetencyEvidence } from "./CompetencyEvidence";
import { exampleCompetencies } from "./learning-examples";
import {
	type CountedQuestion,
	countedQuestion,
	type OwnQuestion,
	type Reader,
} from "./question-status";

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

const QUESTIONS: Record<string, OwnQuestion[]> = {
	"packaging-work-for-review": packagingQuestions,
	"scope-one-concern": [oneConcern, oneSitting],
	"explain-the-change": [saysWhy, linkedIssue],
	"testing-your-changes": [testsCoverChange, testFailsWithoutChange],
	"failing-test-first": [testFailsWithoutChange],
	"acting-on-review-feedback": [threadsAnswered, oneConcern],
};
const questionsOf = (key: string) => QUESTIONS[key] ?? [];

export const competencies: CompetencyEvidence<OwnQuestion>[] = exampleCompetencies.map(
	(competency) => ({
		...competency,
		questions: questionsOf(competency.key),
		outcomes: competency.outcomes.map((outcome) => ({
			...outcome,
			questions: questionsOf(outcome.key),
		})),
	}),
);

/** The same competencies before the first review. */
export const withoutQuestions: CompetencyEvidence<OwnQuestion>[] = competencies.map(
	(competency) => ({
		...competency,
		questions: [],
		outcomes: competency.outcomes.map((outcome) => ({ ...outcome, questions: [] })),
	}),
);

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
	(competency) => ({
		...competency,
		questions: forEveryone(competency.questions),
		outcomes: competency.outcomes.map((outcome) => ({
			...outcome,
			questions: forEveryone(outcome.questions),
		})),
	}),
);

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
