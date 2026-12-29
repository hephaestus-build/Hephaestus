import type { Reader } from "../../docker/agents/practice-scripts/host/contract.ts";
import { isJsonObject } from "../../docker/agents/practice-scripts/lib/core/json.ts";
import { type connection, writeSyntheticFeedback } from "./live.ts";

const retry = {
	key: "record-retry-outcomes",
	name: "Record retry outcomes",
	text: "Record the final outcome of each retry path so an operator can trace a failure.",
};
const checkpoint = {
	key: "keep-checkpoint-identities",
	name: "Keep checkpoint identities",
	text: "Keep the checkpoint identity through a reset so its recorded events remain connected.",
};
const checksum = {
	key: "verify-checksums",
	name: "Verify checksums",
	text: "Compare the recorded checksum before importing or exporting an artifact.",
};

function finding(
	id: string,
	practice: typeof retry,
	what: string,
	why: string,
	path: string,
	startLine: number,
	quote: string,
) {
	return {
		id,
		practice,
		outcome: "NOT_MET",
		reason: why,
		problems: [
			{
				what,
				why,
				severity: "MAJOR",
				evidence: [
					{ index: 0, path, startLine, endLine: startLine + quote.split("\n").length - 1, quote },
				],
			},
		],
	};
}

function earlier(value: ReturnType<typeof finding>, work: string, at: string) {
	return {
		id: value.id,
		practice: value.practice.key,
		work,
		at,
		reason: value.reason,
		problems: value.problems,
	};
}

const allow = async () => undefined;

type SyntheticOptions = Parameters<typeof writeSyntheticFeedback>[1];

async function samplePage(
	name: string,
	readers: readonly Reader[],
	page: Reader,
	options: SyntheticOptions,
	count: number,
) {
	const attempts = [];
	for (let sample = 1; sample <= count; sample += 1) {
		const result = await writeSyntheticFeedback(readers, { ...options, calls: 1 }, allow);
		const reader = result.readers.find(({ id }) => id === page.id);
		if (reader === undefined) {
			throw new Error(`The sample did not return ${page.id}.`);
		}
		const { answer } = reader;
		attempts.push({
			sample,
			...reader,
			cards: isJsonObject(answer) && Array.isArray(answer.cards) ? answer.cards.length : 0,
			requestedModel: options.model.id,
			providerFailed: result.providerFailed,
		});
	}
	return {
		case: name,
		cards: attempts.reduce((total, attempt) => total + attempt.cards, 0),
		withCards: attempts.filter(({ status }) => status === "WRITTEN").length,
		nothingToSay: attempts.filter(({ status }) => status === "NOTHING_TO_SAY").length,
		failed: attempts.filter(({ status }) => status === "FAILED").length,
		attempts,
	};
}

export async function feedbackProof(options: ReturnType<typeof connection>, samples = 0) {
	const traced = { ...options, recordInputs: true };
	const work: Reader = {
		id: "work",
		place: "WORK",
		person: "1",
		results: [
			{
				...finding(
					"work-retry",
					retry,
					"The public retry queue loses the final outcome",
					"The queue acknowledges the job without recording whether retries succeeded or ran out.",
					"queue/retry.ts",
					24,
					"export async function finishRetry(job: Job) {\n  await queue.ack(job);\n}",
				),
				lineNotes: false,
			},
		],
		said: [],
	};
	const first: Reader = {
		id: "page-one",
		place: "PAGE",
		person: "1",
		results: [
			finding(
				"cache-checkpoint",
				checkpoint,
				"The reset replaces the marigold checkpoint identity",
				"The reset drops the identity that connects the checkpoint to its recorded events.",
				"cache/reset.ts",
				17,
				"function resetCache(cache: Cache) {\n  cache.checkpoint = { label: 'marigold', id: newId() };\n}",
			),
		],
		said: [],
		earlier: [
			earlier(
				finding(
					"job-checkpoint",
					checkpoint,
					"The cleanup replaces the marigold checkpoint identity",
					"The cleanup creates an identity and loses the link to the checkpoint's earlier events.",
					"jobs/cache/purge.ts",
					45,
					"function purgeExpired(cache: Cache) {\n  cache.rebuildCheckpoint('marigold', newId());\n}",
				),
				"Cache cleanup #31",
				"2026-12-20T08:00:00Z",
			),
			earlier(
				finding(
					"warm-checkpoint",
					checkpoint,
					"The warm start replaces the marigold checkpoint identity",
					"A warm start detaches the existing checkpoint's events when it generates a different id.",
					"cache/warm.ts",
					26,
					"function warmCache(cache: Cache) {\n  return cache.rebuildCheckpoint('marigold', newId());\n}",
				),
				"Warm start #28",
				"2026-12-10T08:00:00Z",
			),
		],
	};
	const second: Reader = {
		id: "page-two",
		place: "PAGE",
		person: "2",
		results: [
			finding(
				"report-import",
				checksum,
				"The violet artifact is loaded before its checksum is compared",
				"An invalid artifact can reach the importer before it is checked.",
				"reports/load.ts",
				39,
				"function importReport(artifact: Artifact) {\n  return loadReport('violet', artifact.bytes);\n}",
			),
		],
		said: [],
		earlier: [
			earlier(
				finding(
					"report-export",
					checksum,
					"The violet artifact is sent before its checksum is compared",
					"Recipients can receive a corrupt artifact with a recorded checksum that does not match it.",
					"reports/export.ts",
					27,
					"function sendReport(artifact: Artifact) {\n  return publishReport('violet', artifact.bytes);\n}",
				),
				"Send reports #18",
				"2026-12-22T09:00:00Z",
			),
			earlier(
				finding(
					"report-backfill",
					checksum,
					"The violet artifact is restored without comparing its checksum",
					"The restore can publish corrupt data as trusted.",
					"reports/backfill.ts",
					9,
					"function backfillReport(artifact: Artifact) {\n  return restoreReport('violet', artifact);\n}",
				),
				"Report backfill #14",
				"2026-12-18T09:00:00Z",
			),
		],
	};
	const repeated = {
		id: "repeated-missing-outcome",
		practice: retry,
		outcome: "NOT_MET",
		reason:
			"The queue acknowledges the job without recording whether retries succeeded or ran out.",
		problems: [
			{
				what: "The retry result is missing from the queue's record.",
				why: "The record cannot distinguish success from exhaustion.",
				severity: "MAJOR",
				evidence: [],
			},
		],
	};
	const nothingOnWork: Reader = {
		...work,
		id: "nothing-work",
		results: [{ ...repeated, lineNotes: false }],
		said: [
			{
				at: "2026-12-28T15:00:00Z",
				text: "Record whether retries succeeded or ran out before acknowledging the job.",
			},
		],
	};
	const differentProblems: Reader = {
		...first,
		id: "different-problems-page",
		results: [repeated],
		earlier: [
			earlier(
				finding(
					"redacted-outcome",
					retry,
					"The record includes a full user name",
					"The event records personal information where an opaque operation identifier is sufficient.",
					"reminders/audit.ts",
					8,
					"eventLog.record({ operation: 'retry', name: customer.fullName });",
				),
				"Reminder reporting #19",
				"2026-12-19T06:00:00Z",
			),
			earlier(
				finding(
					"incorrect-clock",
					retry,
					"The event records the planned start time after a retry",
					"The reported timestamp cannot show when the call actually completed.",
					"tickets/record.ts",
					14,
					"eventLog.record({ operation: 'retry', completedAt: ticket.plannedAt });",
				),
				"Ticket events #16",
				"2026-12-16T06:00:00Z",
			),
		],
	};
	const nothingOnPage = { ...differentProblems, id: "nothing-page", earlier: [] };
	const welcome = finding(
		"retry-notification",
		retry,
		"The exhausted notification leaves no outcome",
		"The handler drops an exhausted notification without recording its final state.",
		"notify/welcome.ts",
		51,
		"function finishWelcomeRetry(job: Job) {\n  if (job.exhausted) return queue.drop(job);\n  return queue.schedule(job);\n}",
	);
	const reminder = finding(
		"retry-reminder",
		retry,
		"The reminder leaves no outcome when retries stop",
		"The reminder exits on the final attempt without recording that delivery failed.",
		"notify/reminders.ts",
		68,
		"function finishReminder(job: Job) {\n  if (job.lastAttempt) return;\n  queue.schedule(job);\n}",
	);
	const weekly = finding(
		"retry-newsletter",
		retry,
		"The newsletter drops exhausted attempts before recording the outcome",
		"An exhausted queue item looks like an item that never ran.",
		"notify/newsletter.ts",
		37,
		"function finishNewsletter(job: Job) {\n  if (job.exhausted) return;\n  return queue.schedule(job);\n}",
	);
	const placedWork = { ...work, id: "place-work", results: [{ ...welcome, lineNotes: true }] };
	const placedPage = {
		...first,
		id: "place-page",
		results: [welcome],
		earlier: [
			earlier(reminder, "Reminder delivery #9", "2026-12-21T06:00:00Z"),
			earlier(weekly, "Weekly newsletter #6", "2026-12-11T06:00:00Z"),
		],
	};
	const rows = [
		{ case: "work", ...(await writeSyntheticFeedback([work], traced, allow)) },
		{
			case: "two-private-readers",
			...(await writeSyntheticFeedback([work, first, second], traced, allow)),
		},
		{
			case: "different-problems-in-one-practice",
			...(await writeSyntheticFeedback([differentProblems], traced, allow)),
		},
		{
			case: "nothing-to-say",
			...(await writeSyntheticFeedback([nothingOnWork, nothingOnPage], traced, allow)),
		},
		{
			case: "failed-call",
			...(await writeSyntheticFeedback([work], { ...traced, calls: 1 }, allow, work.id)),
		},
		{
			case: "work-and-page-with-a-place",
			...(await writeSyntheticFeedback([placedWork, placedPage], traced, allow)),
		},
		{
			case: "connection-failed",
			...(await writeSyntheticFeedback(
				[work],
				{
					url: "http://127.0.0.1:0/v1/chat/completions",
					model: options.model,
					calls: 1,
					recordInputs: true,
				},
				allow,
			)),
		},
	];
	const byReader = rows[1]?.readers ?? [];
	const workText = JSON.stringify(byReader[0]?.answer ?? null);
	const firstText = JSON.stringify(byReader[1]?.answer ?? null);
	const secondText = JSON.stringify(byReader[2]?.answer ?? null);
	let pageSamples;
	if (samples > 0) {
		const workAnswer = rows.find((row) => row.case === "work-and-page-with-a-place")?.readers[0]
			?.answer;
		const replayWork =
			workAnswer === undefined || workAnswer === null
				? undefined
				: { reader: placedWork.id, answer: workAnswer };
		const positiveReaders = replayWork === undefined ? [placedPage] : [placedWork, placedPage];
		pageSamples = {
			workAnswer: workAnswer ?? null,
			cases: [
				await samplePage(
					"different-problems-in-one-practice",
					[differentProblems],
					differentProblems,
					traced,
					samples,
				),
				await samplePage("nothing-to-say", [nothingOnPage], nothingOnPage, traced, samples),
				await samplePage(
					"work-and-page-with-a-place",
					positiveReaders,
					placedPage,
					{ ...traced, replayWork },
					samples,
				),
			],
		};
	}
	return {
		cases: rows.map((row) => ({
			...row,
			readers: row.readers.map((each) => ({ ...each, requestedModel: options.model.id })),
		})),
		privacy: {
			absentFromWork: !/\b(?:marigold|violet)\b/iu.test(workText),
			absentFromFirstPage: !/\bviolet\b/iu.test(firstText),
			absentFromSecondPage: !/\bmarigold\b/iu.test(secondText),
			firstPageHasMarigold: /\bmarigold\b/iu.test(firstText),
			secondPageHasViolet: /\bviolet\b/iu.test(secondText),
		},
		pageSamples,
	};
}
