import type { EvidenceCitation } from "@/api/types.gen";
import type { Call, Facts, Result } from "@/areas/reviews/admin/practice-reviews/review-call-types";
import {
	asEvidencePlace,
	type ReviewCaseContext,
	type ReviewCasePlace,
	type ReviewCaseSubject,
} from "@/areas/reviews/review-page/review-case-model";

import { courseResults, courseReviews } from "./overview";

type CourseResult = (typeof courseResults)[number];
type CourseReview = (typeof courseReviews)[number];

const alex = { kind: "person", id: "alex", name: "Alex Rivera" } satisfies ReviewCaseSubject;
const priya = { kind: "person", id: "priya", name: "Priya Nair" } satisfies ReviewCaseSubject;
const sam = { kind: "person", id: "sam", name: "Sam Lindqvist" } satisfies ReviewCaseSubject;
const work = { kind: "work", id: "work", name: "Work as a whole" } satisfies ReviewCaseSubject;

export const exampleCalls = [
	{
		id: "71000000-0000-4000-8000-000000000001",
		phase: "Read the work",
		label: "Read the description",
		status: "finished",
		seconds: 2,
		tokens: 540,
		paths: ["Pull request description"],
		prompt:
			"Read the pull request description. Explain whether it gives the reason for the client timeout and tells a reviewer how to reproduce it.",
		output:
			"The description lists the changed paths. It gives no reason for the timeout or instructions to verify it.",
	},
	{
		id: "71000000-0000-4000-8000-000000000002",
		phase: "Check the practices",
		label: "Check the retry and its tests",
		status: "finished",
		seconds: 9,
		tokens: 1480,
		paths: ["src/queue/retry.ts", "src/queue/worker.ts", "test/queue/retry.test.ts"],
		prompt:
			"Read the retry, worker, and test files. Check whether the focused test exercises a timeout.",
		output:
			"The retry passes a client timeout to the worker. The test asserts the error returned for a slow request.",
	},
	{
		id: "71000000-0000-4000-8000-000000000003",
		phase: "Check the practices",
		label: "Read the review comments",
		status: "finished",
		seconds: 6,
		tokens: 930,
		paths: ["Review comments"],
		prompt:
			"Read the review conversation. Check which participants answered requests to explain their changes.",
		output:
			"Two replies address the requested checks. One reply confirms a settings change without saying why it belongs in this pull request.",
	},
	{
		id: "71000000-0000-4000-8000-000000000004",
		phase: "Check the practices",
		label: "Check the generated settings",
		status: "failed",
		seconds: 12,
		tokens: 410,
		paths: ["generated/settings.json"],
		prompt: "Read the generated settings and check whether they belong in this pull request.",
		output: null,
	},
] as const;

const descriptionText =
	"Updated src/queue/retry.ts and src/queue/worker.ts.\nAdded a retry timeout test.";
const retryText =
	"export function retry(request: Request) {\n  const signal = AbortSignal.timeout(RETRY_TIMEOUT_MS);\n  return retryQueue.enqueue(request, { signal });\n}";
const workerText =
	"const next = await queue.take();\nif (next) {\n  await run(next.request, { signal: next.signal });\n}";
const testText =
	'it("rejects a retry after the client timeout", async () => {\n  await expect(retry(slowRequest)).rejects.toThrow("Timeout");\n});';

const caseFacts: Facts = {
	read: [
		{
			source: "scm.pull-request.diff",
			read: 3,
			of: 4,
			missed: ["generated/settings.json"],
		},
	],
	agents: { asked: 4, failed: 1 },
	notCaptured: ["1 diagram"],
};

export function caseWorkflowCalls(review: CourseReview, records: CourseResult[]): Call[] {
	const root = "review-workflow";
	const start = new Date(review.createdAt).getTime();
	const at = (seconds: number) => new Date(start + seconds * 1000).toISOString();
	const results: Result[] = records.map((result) => {
		const subject = subjectOf(result);
		return {
			practice: result.practiceSlug,
			person: subject.kind === "person" ? subject.id : null,
			outcome: result.outcome,
			reason: result.summary ?? evidenceSummary(result.practiceSlug),
			evidence: resultPlaces(result),
		};
	});
	return [
		{
			id: root,
			kind: "WORKFLOW",
			status: "SUCCEEDED",
			askedAt: at(0),
			startedAt: at(1),
			endedAt: at(18),
			asked: {
				workflow: "Review the retry change",
				practices: [...new Set(results.map(({ practice }) => practice))],
				people: [...new Set(results.flatMap(({ person }) => (person === null ? [] : [person])))],
			},
			answer: results,
			facts: caseFacts,
		},
		...exampleCalls.map((call, index): Call => {
			const { prompt, output, paths, tokens } = call;
			const ended = index + 2 + call.seconds;
			const failed = call.status === "failed";
			return {
				id: call.id,
				parent: root,
				kind: "AGENT",
				phase: call.phase,
				label: call.label,
				model: index === 1 ? "strong" : "quick",
				status: failed ? "FAILED" : "SUCCEEDED",
				askedAt: at(index + 1),
				startedAt: at(index + 2),
				endedAt: at(ended),
				asked: { prompt, parts: [{ title: "Work to read", paths: [...paths] }] },
				answer: output ?? undefined,
				failure: failed
					? { reason: "TIME", message: "The call reached its time limit." }
					: undefined,
				tokens,
				did: paths.map((on) => ({
					at: start + (index + 2) * 1000,
					tool: "Read",
					on,
					failed: failed ? true : undefined,
				})),
			};
		}),
	];
}

function examplePlace(number: number, input: Omit<ReviewCasePlace, "id">): ReviewCasePlace {
	return { ...input, id: `72000000-0000-4000-8000-${String(number).padStart(12, "0")}` };
}

const description = examplePlace(1, {
	source: "scm.pull-request.core",
	path: "Pull request description",
	line: 1,
	endLine: 2,
	quote: descriptionText,
	by: alex.id,
	call: exampleCalls[0].id,
});
const retry = examplePlace(2, {
	source: "scm.pull-request.diff",
	path: "src/queue/retry.ts",
	line: 14,
	endLine: 17,
	quote: retryText,
	by: alex.id,
	change: "added",
	call: exampleCalls[1].id,
	context: {
		startLine: 12,
		lines: [
			"const RETRY_TIMEOUT_MS = 5000;",
			"",
			...retryText.split("\n"),
			"",
			"export { RETRY_TIMEOUT_MS };",
		],
	},
});
const worker = examplePlace(3, {
	source: "scm.pull-request.diff",
	path: "src/queue/worker.ts",
	line: 32,
	endLine: 35,
	quote: workerText,
	by: alex.id,
	change: "unchanged",
	call: exampleCalls[1].id,
	context: {
		startLine: 30,
		lines: ["export async function runNext() {", "", ...workerText.split("\n"), "}"],
	},
});
const test = examplePlace(4, {
	source: "scm.pull-request.diff",
	path: "test/queue/retry.test.ts",
	line: 21,
	endLine: 23,
	quote: testText,
	by: alex.id,
	change: "added",
	call: exampleCalls[1].id,
	context: {
		startLine: 19,
		lines: [
			"const slowRequest = requestThatTakesLongerThan(RETRY_TIMEOUT_MS);",
			"",
			...testText.split("\n"),
			"",
		],
	},
});

const COMMENTS = "engaging-with-inline-review-comments";
const VERIFY = "states-how-to-verify-the-change";
const DESCRIBE = "describe-what-and-why";
const TESTS = "ships-tests-with-the-change";
const FAILURE_PATH = "exercise-the-failure-path";
const REVIEWABLE = "keep-the-change-reviewable";

const descriptionFacts: Facts = {
	read: [{ source: "scm.pull-request.core", read: 1, of: 1 }],
	agents: { asked: 1, failed: 0 },
	notCaptured: [],
};
const factsByPractice: Partial<Record<string, Facts>> = {
	[DESCRIBE]: descriptionFacts,
	[VERIFY]: descriptionFacts,
	[TESTS]: {
		read: [{ source: "scm.pull-request.diff", read: 1, of: 1 }],
		agents: { asked: 1, failed: 0 },
		notCaptured: [],
	},
	[FAILURE_PATH]: {
		read: [{ source: "scm.pull-request.diff", read: 3, of: 3 }],
		agents: { asked: 1, failed: 0 },
		notCaptured: [],
	},
	[COMMENTS]: {
		read: [{ source: "scm.pull-request.comments", read: 3, of: 3 }],
		agents: { asked: 1, failed: 0 },
		notCaptured: [],
	},
};

export function casePredecessor(entry: CourseReview | undefined) {
	return entry === undefined
		? undefined
		: courseReviews.find(
				(earlier) =>
					earlier.item.id === entry.item.id &&
					earlier.createdAt < entry.createdAt &&
					courseResults.some(({ reviewId }) => reviewId === earlier.id),
			);
}

export function completeCaseRecords(entry: CourseReview) {
	const records = courseResults.filter(({ reviewId }) => reviewId === entry.id);
	const comments = records.find(({ practiceSlug }) => practiceSlug === COMMENTS);
	if (comments === undefined) {
		return records;
	}
	return [
		...records.map((result) => ({
			...result,
			summary: result.summary ?? evidenceSummary(result.practiceSlug),
		})),
		{
			...comments,
			id: "73000000-0000-4000-8000-000000000001",
			outcome: "NOT_MET",
			severity: "MINOR",
			summary: "The reply does not explain why the settings change belongs here.",
			problems: [
				{
					id: "73100000-0000-4000-8000-000000000001",
					severity: "MINOR",
					summary: "The reply does not explain why the settings change belongs here.",
				},
			],
			problemCount: 1,
		},
		{
			...comments,
			id: "73000000-0000-4000-8000-000000000002",
			outcome: "MET",
			severity: null,
			summary: "Sam answered how the worker handles a timeout.",
			problems: [],
			problemCount: 0,
		},
	] satisfies CourseResult[];
}

export function previousCaseRecords(entry: CourseReview, current: CourseResult[]): CourseResult[] {
	return current
		.filter((record) => {
			const owner = subjectOf(record);
			return owner.kind === "work" || owner.id === alex.id;
		})
		.map((record, index) => {
			const previous = {
				...record,
				id: `74000000-0000-4000-8000-${String(index + 1).padStart(12, "0")}`,
				reviewId: entry.id,
				item: entry.item,
				recordedAt: entry.completedAt ?? entry.createdAt,
			};
			if (record.practiceSlug !== TESTS) {
				return previous;
			}
			return {
				...previous,
				outcome: "NOT_MET",
				severity: "MINOR",
				summary: "The test checks that retries queue, but never exercises the timeout.",
				problemCount: 1,
				problems: [
					{
						id: "74100000-0000-4000-8000-000000000001",
						severity: "MINOR",
						summary: "Add a test for a request that runs past the timeout.",
					},
				],
			};
		});
}

function evidenceSummary(practice: string) {
	switch (practice) {
		case TESTS: {
			return "The retry test is part of the change and checks the timeout.";
		}
		case FAILURE_PATH: {
			return "A slow request is expected to return a timeout error.";
		}
		case COMMENTS: {
			return "Alex answered the reviewer’s request for a focused test.";
		}
		default: {
			return "The work shows how this practice is followed.";
		}
	}
}

const commentNumbers = new Map([
	[priya.id, 6],
	[sam.id, 7],
]);

function commentPlace(stored: CourseResult) {
	const person = subjectOf(stored);
	const number = commentNumbers.get(person.id) ?? 5;
	return examplePlace(number, {
		source: "scm.pull-request.comments",
		path: person.name,
		line: 1,
		endLine: 1,
		quote: commentQuote(number),
		by: person.id,
		call: exampleCalls[2].id,
	});
}

function subjectOf(result: CourseResult) {
	if (result.id === "73000000-0000-4000-8000-000000000001") {
		return priya;
	}
	if (result.id === "73000000-0000-4000-8000-000000000002") {
		return sam;
	}
	return [DESCRIBE, VERIFY, COMMENTS].includes(result.practiceSlug) ? alex : work;
}

function resultPlaces(result: CourseResult) {
	switch (result.practiceSlug) {
		case DESCRIBE:
		case VERIFY: {
			return [description];
		}
		case TESTS: {
			return [test];
		}
		case FAILURE_PATH: {
			return [retry, worker, test];
		}
		case COMMENTS: {
			return [commentPlace(result)];
		}
		default: {
			return [];
		}
	}
}

export function completeCaseContext(
	records: CourseResult[],
	includeCalls = false,
): ReviewCaseContext {
	const people = records.map(subjectOf).filter(({ kind }) => kind === "person");
	return {
		people: Object.fromEntries(people.map(({ id, name }) => [id, name])),
		results: Object.fromEntries(
			records.map((result) => {
				const subject = subjectOf(result);
				return [
					result.id,
					{
						person: subject.kind === "work" ? null : subject.id,
						reason: result.summary ?? undefined,
						evidence: resultPlaces(result).map((place) =>
							includeCalls ? place : { ...place, call: undefined },
						),
					},
				];
			}),
		),
		practiceFacts: Object.fromEntries(
			records.flatMap(({ practiceSlug }) => {
				const facts = factsByPractice[practiceSlug];
				return facts === undefined ? [] : [[practiceSlug, facts] as const];
			}),
		),
	};
}

export function unreturnedPractice(practice: CourseReview["practices"][number]) {
	return practice.practiceSlug === REVIEWABLE
		? { ...practice, status: "FAILED" as const, reason: "EVIDENCE_NOT_READ" }
		: practice;
}

export function visibleToAlex(result: CourseResult) {
	return subjectOf(result).id === alex.id;
}

export function caseCitations(result: CourseResult, previous = false): EvidenceCitation[] {
	return resultPlaces(result).map((place) => ({
		...asEvidencePlace(place),
		sourcePath: null,
		commit: null,
		verification: null,
		quote: previous ? earlierQuote(place) : place.quote,
	}));
}

function earlierQuote(place: ReviewCasePlace) {
	if (place.id === description.id) {
		return "Update the queue.";
	}
	if (place.id === retry.id) {
		return retryText.replace("AbortSignal.timeout(RETRY_TIMEOUT_MS)", "undefined");
	}
	if (place.id === test.id) {
		return 'it("queues a retry", async () => {\n  await expect(retry(slowRequest)).resolves.toBeDefined();\n});';
	}
	return place.quote;
}

function commentQuote(number: number) {
	if (number === 6) {
		return "I changed the generated settings too.";
	}
	if (number === 7) {
		return "The worker passes the timeout signal to the request and surfaces the timeout error.";
	}
	return "I added a focused test that fails if the request runs past the timeout.";
}
