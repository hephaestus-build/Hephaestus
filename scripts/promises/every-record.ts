/** A reviewed workspace with one thing of each kind that a request can name. */
import { strict as assert } from "node:assert";
import { randomBytes, randomInt, randomUUID } from "node:crypto";

import { asArray, asRecord, asString, parseJson } from "../lib/json.ts";
import { registerSlackApp } from "../lib/slack-turn.ts";
import { AiClient } from "./ai-client.ts";
import {
	boardReviews,
	boardTexts,
	reviewedBoard,
	reviewedWorkspace,
	SOURCE,
} from "./reviewed-workspace.ts";
import type { Values } from "./routes.ts";
import { eventually, type Person } from "./server.ts";
import { STAND_IN } from "./stand-in.ts";
import {
	accountOf,
	answeredQuestion,
	disconnectedGitHub,
	finishedWorkReview,
	stoppedProject,
	storedCall,
	storedRun,
	groupAtProvider,
	storedEntry,
	type TeamWorkspace,
} from "./state.ts";

const DAY = 86_400_000;

const idOf = (value: Readonly<Record<string, unknown>>, name = "id") => String(value[name]);

const programWith = (step: string) => ({
	name: "First release",
	purpose: "Ship a first version that others can try.",
	startsOn: "2027-01-04",
	endsOn: "2027-02-14",
	timeZone: "Europe/Berlin",
	steps: [{ key: step, name: "First change merged", dueOn: "2027-01-15" }],
	moments: [],
});

/** The server finds work by its address only at an HTTPS server, which the stand-in is not. No request gets an answer there. */
const GITLAB = "https://gitlab.invalid";

/**
 * Starts a sync of the workspace's connection and returns its job. The server runs few syncs at a time, and the other
 * tests start some too. A person may ask for 10 in an hour, and each try counts, so few tries leave enough for the
 * requests that follow.
 */
async function startSync(
	person: Person,
	{ slug, connectionId }: Pick<TeamWorkspace, "slug" | "connectionId">,
) {
	const sync = `/workspaces/${slug}/connections/${connectionId}/sync`;
	let waitingForJob = false;
	return eventually(
		"the start of the sync",
		async () => {
			if (waitingForJob) {
				const state = asRecord(await person.json("GET", sync), "sync status");
				if (state.activeJob != null) {
					return;
				}
			}

			const { status, text } = await person.request("POST", `${sync}/jobs`, {
				type: "RECONCILIATION",
			});
			// A 200 returns an existing job. Only a 202 gives this test its own job.
			waitingForJob =
				status === 200 ||
				(status === 409 &&
					asRecord(parseJson(text), "sync conflict").detail ===
						"Try again when the sync for new sources finishes.");
			if (waitingForJob || status === 503) {
				return;
			}
			assert.equal(status, 202, `the start of the sync answered ${status}: ${text}`);
			return asRecord(parseJson(text), "sync");
		},
		{ pause: 8000 },
	);
}

/** Start one private test on the same Workflow that checks the work. */
export async function testWork(
	person: Person,
	place: string,
	workflow: string,
	version: string,
	itemId: string,
) {
	const report = asRecord(
		await person.json("POST", `${place}/calibration/tests`, {
			workflow,
			version,
			cases: [],
			item: { practiceSlug: workflow, itemId },
			requestKey: randomUUID(),
		}),
		"test report",
	);
	const [test] = asArray(report.itemTests, "item tests");
	return asString(asRecord(test, "item test").review, "review");
}

/** `gitlab` is the address of the workspace's GitLab. Only the stand-in answers. */
export async function everyRecord({ gitlab = STAND_IN } = {}) {
	const base = await reviewedWorkspace({ gitlab });
	const { place, ids, workspace, review, mergeRequest } = base;
	const { owner, developer } = base.people;
	const made = async (path: string, body: unknown, who = owner, headers = {}) =>
		asRecord(await who.json("POST", `${place}${path}`, body, headers), path);

	const schedule = await made("/practices/review-schedules", {
		itemKind: "gitlab.merge_request",
		cadence: "WEEKLY",
		enabled: false,
		lookbackDays: 7,
		budgetUsd: null,
	});
	const now = Date.now();
	const batch = await made(
		"/practices/review-batches",
		{
			itemKind: "gitlab.merge_request",
			from: new Date(now - 3 * DAY).toISOString(),
			to: new Date(now).toISOString(),
			budgetUsd: null,
		},
		owner,
		{ "idempotency-key": randomUUID() },
	);
	const modelConnection = await made("/llm/connections", {
		displayName: "Own",
		baseUrl: `${STAND_IN}/model/v1`,
		apiProtocol: "openai-completions",
		authMode: "BEARER",
		apiKey: base.keys.model,
		enabled: true,
	});
	const model = await made(`/llm/connections/${idOf(modelConnection)}/models`, {
		displayName: "Own",
		upstreamModelId: "own",
		pricingMode: "NO_CHARGE",
		priceNote: "A stand-in",
	});
	// A saved case binds the AI choices of its owner and the people whose work it holds.
	await owner.json("PUT", "/user/ai-choice", { choice: "CLOUD" });
	const savedCase = await made("/calibration/test-cases", {
		trial: { practiceSlug: ids.practiceSlug, itemId: ids.itemId },
	});
	const caseRef = idOf(savedCase, "id");
	const practice = await storedEntry(workspace, ids.practiceSlug);
	// A second real version lets a report name a version of another workspace on either side.
	const select = async (itemKind: string) => {
		await owner.json("PUT", `${place}/workflows/from-practices/${ids.practiceSlug}`, { itemKind });
		const workflow = await made("/calibration/workflow", { workflow: ids.practiceSlug });
		return asString(workflow.active, "active Workflow version");
	};
	const comparisonVersion = await select("issue");
	const workflowVersion = await select("pull_request");
	assert.notEqual(comparisonVersion, workflowVersion);
	const trial = await testWork(owner, place, ids.practiceSlug, workflowVersion, ids.itemId);
	const job = await startSync(owner, workspace);
	const room = await made(`/conversations?requestId=${randomUUID()}`, {}, developer);

	const boardWorkflow = await boardReviews(base);
	const editor = await developer.inTheEditor(ids.accountId);
	const texts = boardTexts();
	const board = await reviewedBoard(place, editor, boardWorkflow, texts);
	const workReview = await finishedWorkReview(ids.reviewId, SOURCE);
	const own = await storedRun(ids.resultId, "Personal review.");
	const operational = await storedRun(workReview.resultId, "Work review.");
	const atProvider = await groupAtProvider(workspace, developer);
	const directory = asRecord(await owner.json("GET", `${place}/people`), "people");
	const person = asArray(directory.content, "people")
		.map((row) => asRecord(row, "person"))
		.find((row) => row.member != null && asRecord(row.member, "member").id === ids.accountId);
	assert.ok(person, "the developer is in the workspace directory");
	const [linked] = asArray(person.accounts, "accounts");

	const step = `merged-${workspace.id}`;
	const program = await made("/admin/plans/programs", { draft: programWith(step) });
	const programId = idOf(program);
	// The reads of a member and of a version answer only for a published program.
	await owner.json("PATCH", `${place}/admin/plans/programs/${programId}/status`, {
		revision: program.revision,
		status: "PUBLISHED",
	});

	const reviewSettings = await owner.json("GET", `${place}/admin/review-settings`);
	const onboarding = await owner.json("GET", `${place}/onboarding/settings`);
	// An example that people read, with a draft, and a competency.
	const learningEntry = `learning-${workspace.id}`;
	const competency = `competency-${workspace.id}`;
	for (const [key, type] of [
		[learningEntry, "EXAMPLE"],
		[competency, "COMPETENCY"],
	] as const) {
		const isExample = type === "EXAMPLE";
		const content = {
			name: key,
			summary: "A sentence.",
			page: null,
			pictures: [],
			doneWhen: null,
			minutes: null,
			source: isExample ? "WEB" : null,
			webAddress: isExample ? "https://example.org/example" : null,
			place: null,
		};
		const entry = `${place}/learning/entries/${key}`;
		await owner.json("POST", `${place}/learning/entries`, {
			key,
			type,
			icon: null,
			color: null,
			helpsWith: [],
			content,
		});
		const { revision } = asRecord(await owner.json("GET", `${entry}/draft`), "draft");
		await owner.json("POST", `${entry}/draft/publish`, { expectedRevision: revision });
		await owner.json("PUT", `${entry}/draft`, {
			expectedRevision: null,
			currentVersion: 1,
			content,
		});
	}
	const { question, findingVersion } = await answeredQuestion(
		workReview.reviewId,
		ids.accountId,
		learningEntry,
	);
	const [goal] = asArray(
		await owner.json("POST", `${place}/plans/goals`, { outcome: competency }),
		"goals of the owner",
	);
	const values: Values = {
		account: ids.accountId,
		accountKey: asString(asRecord(linked, "account").key, "account key"),
		batch: idOf(batch),
		boardKey: board.key,
		boardWorkflow,
		boardReview: board.review,
		boardResult: board.resultId,
		boardVersion: board.version,
		competency,
		connection: workspace.connectionId,
		conversation: idOf(room),
		workRun: operational.run,
		runTarget: operational.target,
		workDetail: operational.detail,
		personalRun: own.run,
		personalDetail: own.detail,
		entry: ids.entryId,
		feedback: review.feedbackId,
		findingVersion,
		address: `${gitlab}/${workspace.project}/-/merge_requests/${mergeRequest.provider.number}`,
		goal: idOf(asRecord(goal, "goal")),
		groupAtProvider: atProvider.id,
		item: ids.itemId,
		job: idOf(job),
		learningEntry,
		login: ids.login,
		program: programId,
		model: idOf(model),
		modelConnection: idOf(modelConnection),
		onboardingRevision: idOf(asRecord(onboarding, "onboarding settings"), "revision"),
		owner: await accountOf(owner),
		personKey: asString(person.key, "person key"),
		placeKey: `gitlab.group.${atProvider.id}`,
		practice: ids.practiceSlug,
		practiceId: practice.id,
		practiceVersion: practice.version,
		caseRef,
		workflowVersion,
		comparisonVersion,
		problem: ids.problemId,
		project: workspace.project,
		projectRow: workspace.projectRow,
		question,
		repositoryItem: workspace.repositoryId,
		result: ids.resultId,
		review: ids.reviewId,
		reviewSettingsEtag: idOf(asRecord(reviewSettings, "review settings"), "etag"),
		schedule: idOf(schedule),
		source: workspace.connectionId,
		step,
		trial,
		turn: base.turnId,
		user: ids.userId,
		workProblem: workReview.problemId,
		workResult: workReview.resultId,
		workReview: workReview.reviewId,
		workspace: workspace.slug,
	};
	return {
		...base,
		secrets: { ...base.secrets, ...texts },
		values,
		editor,
		runs: { own, operational },
	};
}

/** The same with an AI client of the owner, on a server that has the tools for one. An address finds the work here. */
export async function everyRecordWithClient() {
	const base = await everyRecord({ gitlab: GITLAB });
	const { owner } = base.people;
	await stoppedProject(base.workspace);
	const client = await AiClient.of(owner, base.workspace);
	const [grant] = asArray(await owner.json("GET", `${base.place}/mcp-grants`), "grants");
	// Nobody finishes this one at Slack.
	const { registration } = await registerSlackApp(
		async (method, path, body) => owner.json(method, path, body),
		base.place,
		`A${randomBytes(6).toString("hex").toUpperCase()}`,
	);
	await owner.json("POST", `${base.place}/connections`, { kind: "SLACK" });
	const [setup] = asArray(
		await owner.json("GET", `${base.place}/connections/setups`),
		"started setups",
	);
	const values: Values = {
		...base.values,
		appRegistration: registration,
		reconnect: await disconnectedGitHub(base.workspace),
		grant: idOf(asRecord(grant, "grant")),
		setup: idOf(asRecord(setup, "started setup")),
		call: await storedCall(asString(base.values.workReview, "work review")),
		privateCall: await storedCall(
			asString(base.values.review, "developer's review"),
			base.secrets.result,
		),
	};
	return { ...base, values, client };
}

/** A value of the same shape that nothing has. */
export function unknownLike(value: string): string {
	if (/^[0-9a-f]{64}$/u.test(value)) {
		return randomBytes(32).toString("hex");
	}
	if (/^\d+$/u.test(value)) {
		return String(randomInt(1e12, 1e13));
	}
	if (value.startsWith("https:")) {
		return value.replace(/(?<=\/\/[^/]+\/)[^/]+/u, `none-${randomUUID().slice(0, 12)}`);
	}
	if (/^[\w-]{43}$/u.test(value)) {
		return randomBytes(32).toString("base64url");
	}
	return /^[\da-f-]{36}$/u.test(value) ? randomUUID() : `none-${randomUUID().slice(0, 12)}`;
}
