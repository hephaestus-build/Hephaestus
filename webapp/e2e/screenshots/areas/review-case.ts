import { orbitCourse } from "#screenshot-story";
import type {
	EvidenceCitation,
	ReviewCallDetail,
	WorkflowFacts as Facts,
	Asked,
} from "@/api/types.gen";
import {
	reviewCall,
	callDetails,
} from "@/areas/reviews/admin/practice-reviews/review-call-fixtures";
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

const exampleCalls = [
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

export const emptyQuestion: Asked = {
	prompt: null,
	workflow: null,
	args: null,
	data: null,
	parts: [],
	people: [],
	practices: [],
	truncated: false,
};
export function caseWorkflowCalls(
	review: CourseReview,
	records: CourseResult[],
): ReviewCallDetail[] {
	const root = "review-workflow";
	const start = new Date(review.createdAt).getTime();
	const end = Date.parse(review.completedAt ?? review.createdAt);
	const scale = (end - start) / 18;
	const at = (tick: number) => new Date(start + tick * scale);
	const results = records.map((result) => {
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
			...callDetails(
				reviewCall("Review the retry change", {
					id: root,
					kind: "WORKFLOW",
					practiceSlugs: [...new Set(results.map(({ practice }) => practice))],
				}),
			),
			askedAt: at(0),
			startedAt: at(1),
			endedAt: at(18),
			asked: {
				...emptyQuestion,
				workflow: "Review the retry change",
				practices: [...new Set(results.map(({ practice }) => practice))],
				people: [...new Set(results.flatMap(({ person }) => (person === null ? [] : [person])))],
			},
			answer: results,
			facts: caseFacts,
		},
		...exampleCalls.map((call, index): ReviewCallDetail => {
			const { prompt, output, paths, tokens } = call;
			const ended = index + 2 + call.seconds;
			const failed = call.status === "failed";
			const byCall = [[DESCRIBE, VERIFY], [TESTS, FAILURE_PATH], [COMMENTS], [REVIEWABLE]];
			return {
				...callDetails(reviewCall(call.phase)),
				id: call.id,
				parentId: root,
				kind: "AGENT",
				phase: call.phase,
				label: call.label,
				model: index === 1 ? "STRONG" : "QUICK",
				state: failed ? "FAILED" : "SUCCEEDED",
				askedAt: at(index + 1),
				startedAt: at(index + 2),
				endedAt: at(ended),
				asked: { ...emptyQuestion, prompt, parts: [{ title: "Work to read", paths: [...paths] }] },
				answer: output ?? null,
				failureReason: failed ? "TIME" : null,
				failure: failed
					? { reason: "TIME", at: null, message: "The call reached its time limit." }
					: null,
				practiceSlugs: byCall[index] ?? [],
				attempt: 0,
				inputTokens: tokens - 120,
				outputTokens: 120,
				cachedTokens: 80,
				did: paths.map((on) => ({
					at: at(index + 2).getTime(),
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
	context: {
		startLine: 1,
		lines: [
			"## Changes",
			...descriptionText.split("\n"),
			"## Related issue",
			"Retry requests can outlive the client.",
		],
	},
	source: "scm.pull-request.core",
	path: "Pull request description",
	line: 2,
	endLine: 3,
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

export function practiceKey(slug: string) {
	return (
		orbitCourse.practices.find((practice) => practice.slug === slug)?.workspacePracticeSlug ?? slug
	);
}

const COMMENTS = practiceKey("engaging-with-inline-review-comments");
const VERIFY = practiceKey("states-how-to-verify-the-change");
const DESCRIBE = practiceKey("describe-what-and-why");
const TESTS = practiceKey("ships-tests-with-the-change");
const FAILURE_PATH = practiceKey("exercise-the-failure-path");
const REVIEWABLE = practiceKey("keep-the-change-reviewable");

const descriptionFacts: Facts = {
	read: [{ source: "scm.pull-request.core", read: 1, of: 1 }],
	agents: { asked: 1, failed: 0 },
	notCaptured: [],
};
export const factsByPractice: Partial<Record<string, Facts>> = {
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
	const comments = new Map<number, [string, string]>([
		[6, ["Comment on generated settings", "Why does this change include the generated settings?"]],
		[7, ["Comment on the worker", "How does the worker handle a timeout?"]],
	]);
	const [path, question] = comments.get(number) ?? [
		"Comment on the retry test",
		"Can you add a test for a slow request?",
	];
	return examplePlace(number, {
		source: "scm.pull-request.comments",
		path,
		line: 2,
		endLine: 2,
		context: {
			startLine: 1,
			lines: [question, commentQuote(number)],
		},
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

export function traceSubject(result: CourseResult) {
	const subject = subjectOf(result);
	if (subject.kind === "work") {
		return { person: null };
	}
	const accountId = String([alex, priya, sam].indexOf(subject) + 1);
	return { person: { accountId, displayName: subject.name, providerLogin: null, avatarUrl: null } };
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

export function caseEvidencePlaces(result: CourseResult) {
	return resultPlaces(result).map((place) => ({
		...asEvidencePlace(place),
		callId: place.call ?? null,
	}));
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
	};
}

export function unreturnedPractice(practice: CourseReview["practices"][number]) {
	return practice.practiceSlug === REVIEWABLE
		? { ...practice, status: "FAILED" as const, reason: "EVIDENCE_NOT_READ" }
		: practice;
}

export function visibleToAlex(result: CourseResult) {
	const subject = subjectOf(result);
	return subject.kind === "work" || subject.id === alex.id;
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
