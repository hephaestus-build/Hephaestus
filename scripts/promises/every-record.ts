/** A reviewed workspace with one thing of each kind that a request can name. */
import { strict as assert } from "node:assert";
import { randomBytes, randomInt, randomUUID } from "node:crypto";

import { asArray, asRecord, asString, parseJson } from "../lib/json.ts";
import { AiClient } from "./ai-client.ts";
import { BOARD } from "./api-description.ts";
import {
	boardTexts,
	ownPractice,
	privateReviews,
	reviewedBoard,
	reviewedWorkspace,
} from "./reviewed-workspace.ts";
import type { Values } from "./routes.ts";
import { eventually, type Person } from "./server.ts";
import { STAND_IN } from "./stand-in.ts";
import {
	accountOf,
	finishTeamReview,
	storedStep,
	teamAtProvider,
	type TeamWorkspace,
} from "./state.ts";

const BOARD_SOURCE = "team.work.elements";
const DAY = 86_400_000;

/** The file of a practice on a team's board. */
const practiceFile = (contract: string) => `---
format: hephaestus.practice/1
name: Draft
kind: team.board
reviewOn: { events: [] }
about: null
reads:
  contract: ${contract}
  sources: [{ source: ${BOARD_SOURCE}, need: REQUIRED }]
reviewedBy: { by: HEPHAESTUS }
---
The board says why.
`;

const idOf = (value: Readonly<Record<string, unknown>>, name = "id") => String(value[name]);

const planWith = (milestone: string) => ({
	name: "First release",
	goal: "Ship a first version that others can try.",
	startsOn: "2027-01-04",
	endsOn: "2027-02-14",
	timeZone: "Europe/Berlin",
	milestones: [{ key: milestone, name: "First change merged", date: "2027-01-15" }],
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
	return eventually(
		"the start of the sync",
		async () => {
			const { status, text } = await person.request(
				"POST",
				`/workspaces/${slug}/connections/${connectionId}/sync/jobs`,
				{ type: "RECONCILIATION" },
			);
			assert.ok(
				[200, 202, 503].includes(status),
				`the start of the sync answered ${status}: ${text}`,
			);
			return status === 503 ? undefined : asRecord(parseJson(text), "sync");
		},
		{ pause: 8000 },
	);
}

/** `gitlab` is the address of the workspace's GitLab. Only the stand-in answers. */
export async function everyRecord({ gitlab = STAND_IN } = {}) {
	const base = await reviewedWorkspace({ gitlab });
	const { place, ids, workspace, review, mergeRequest } = base;
	const { owner, developer } = base.people;
	const made = async (path: string, body: unknown, who = owner, headers = {}) =>
		asRecord(await who.json("POST", `${place}${path}`, body, headers), path);

	const group = await made("/practice-groups", {
		slug: `group-${workspace.id}`,
		name: "Group",
		description: null,
		color: null,
		icon: null,
		position: null,
		shownToPeople: true,
	});
	const schedule = await made("/practices/review-schedules", {
		itemKind: "scm.pull_request",
		cadence: "WEEKLY",
		enabled: false,
		lookbackDays: 7,
		budgetUsd: null,
	});
	const now = Date.now();
	const batch = await made(
		"/practices/review-batches",
		{
			itemKind: "scm.pull_request",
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
	const practice = asRecord(
		await owner.json("GET", `${place}/practices/${ids.practiceSlug}`),
		"practice",
	);
	// One comparison with one trial. End it, so that the ordinary trial does not wait for it.
	const practiceVersion = asString(
		asRecord(practice.currentVersion, "version").id,
		"practice version",
	);
	const savedCase = await made("/practice-trials/cases", {
		trial: { practiceSlug: ids.practiceSlug, itemId: ids.itemId },
	});
	const caseRef = idOf(savedCase, "caseRef");
	const comparison = await made(
		"/practice-trials/comparisons",
		{ caseRef, practiceVersionIds: [practiceVersion] },
		owner,
		{ "idempotency-key": randomUUID() },
	);
	const [savedTrial] = asArray(comparison.reviewIds, "trials");
	await owner.json("POST", `${place}/practices/reviews/${asString(savedTrial, "trial")}/cancel`);

	const trial = await made(
		"/practice-trials",
		{
			practiceSlug: ids.practiceSlug,
			itemId: ids.itemId,
		},
		owner,
		{ "idempotency-key": randomUUID() },
	);
	const job = await startSync(owner, workspace);
	const conversation = asRecord(await developer.json("GET", `${place}/conversation`), "answer");
	const [turn] = asArray(conversation.activeTurns, "turns");

	const ownBoardPractice = await privateReviews(base);
	const boardPractice = await made(
		"/practices",
		ownPractice(ids.contract, `board-${workspace.id}`, "team.board", [BOARD_SOURCE]),
	);
	const team = idOf(await made("/admin/team-projects", { name: "Team", requestKey: randomUUID() }));
	const ofTeam = `/admin/team-projects/${team}`;
	const ownerAccount = await accountOf(owner);
	// The staff of the workspace read a result about a team only when they are in it.
	for (const account of [ids.accountId, ownerAccount]) {
		await owner.json("PUT", `${place}${ofTeam}/members/${account}`);
	}
	const joinLink = await made(`${ofTeam}/join-link`, undefined);
	const setup = await made(`${ofTeam}/review-setup`, {
		practiceIds: [Number(idOf(boardPractice))],
		requestKey: randomUUID(),
	});
	const editor = await developer.inTheEditor(ids.accountId);
	const texts = boardTexts();
	const ownBoard = await reviewedBoard(place, editor, ownBoardPractice, texts);
	const sourceKey = randomUUID();
	const submitted = await made(
		`/host/teams/${team}/submissions`,
		{
			document: BOARD,
			kind: "team.board",
			normalizer: "figma-selection/1",
			title: "Board",
			sourceKey,
			requestKey: randomUUID(),
		},
		editor,
	);
	const version = idOf(submitted, "versionId");
	const asked = await made(`/team-projects/${team}/reviews`, { versionId: version }, developer);
	const teamReview = idOf(asked, "reviewId");
	const finished = await finishTeamReview(teamReview, BOARD_SOURCE);
	const atProvider = await teamAtProvider(workspace, developer);

	for (const slug of [ids.practiceSlug, idOf(boardPractice, "slug")]) {
		await owner.json("PUT", `${place}/practices/${slug}/group`, { groupSlug: idOf(group, "slug") });
	}

	const milestone = `merged-${workspace.id}`;
	const planned = await made("/admin/mentoring-plans", { draft: planWith(milestone) });
	const plan = idOf(planned);
	// The reads of a member and of a version answer only for a published plan.
	await owner.json("PATCH", `${place}/admin/mentoring-plans/${plan}/status`, {
		revision: planned.revision,
		status: "PUBLISHED",
	});

	const reviewSettings = await owner.json("GET", `${place}/admin/review-settings`);
	const feedbackSettings = await owner.json("GET", `${place}/feedback-settings`);
	const practiceSettings = await owner.json("GET", `${place}/practice-settings`);
	const onboarding = await owner.json("GET", `${place}/onboarding/settings`);
	const drafted = async (slug: string) => {
		const [saved] = asArray(
			await owner.json("PUT", `${place}/practice-drafts/${slug}`, {
				files: { "practice.md": practiceFile(ids.contract) },
			}),
			"drafts",
		);
		return idOf(asRecord(saved, "draft"), "versionId");
	};
	const draft = `draft-${workspace.id}`;
	const draftVersion = await drafted(draft);
	const publishedSlug = `published-${workspace.id}`;
	const publishedVersion = await drafted(publishedSlug);
	await owner.json("POST", `${place}/practice-drafts/${publishedSlug}/publish`, {
		targets: [
			{
				practiceSlug: publishedSlug,
				expectedVersionId: publishedVersion,
				versionId: publishedVersion,
				expectation: null,
				reason: null,
			},
		],
		confirmNotTested: true,
	});
	const audit = asRecord(
		await owner.json("GET", `${place}/config-audit?entityType=WORKSPACE_LLM_MODEL`),
		"workspace audit log",
	);
	const [auditEntry] = asArray(audit.content, "workspace audit entries");
	const values: Values = {
		account: ids.accountId,
		batch: idOf(batch),
		board: idOf(submitted, "itemId"),
		boardPractice: idOf(boardPractice, "slug"),
		connection: workspace.connectionId,
		contract: ids.contract,
		draft,
		draftVersion,
		entry: ids.entryId,
		feedback: review.onWorkId,
		feedbackOnPage: review.privateIds[0] ?? "",
		address: `${gitlab}/${workspace.project}/-/merge_requests/${mergeRequest.provider.number}`,
		group: idOf(group, "slug"),
		item: ids.itemId,
		job: idOf(job),
		joinToken: idOf(joinLink, "token"),
		label: atProvider.labelId,
		login: ids.login,
		milestone,
		auditEntry: idOf(asRecord(auditEntry, "workspace audit entry")),
		model: idOf(model),
		modelConnection: idOf(modelConnection),
		onboardingRevision: idOf(asRecord(onboarding, "onboarding settings"), "revision"),
		owner: ownerAccount,
		ownBoardPractice,
		ownBoardReview: ownBoard.review,
		ownBoardSource: ownBoard.source,
		ownBoardVersion: ownBoard.version,
		plan,
		practice: ids.practiceSlug,
		practiceId: idOf(boardPractice),
		practiceVersion,
		caseRef,
		comparisonId: idOf(comparison, "comparisonId"),
		problem: ids.problemId,
		project: workspace.project,
		repository: atProvider.repositoryId,
		repositoryItem: workspace.repositoryId,
		result: ids.resultId,
		review: ids.reviewId,
		reviewSettingsEtag: idOf(asRecord(reviewSettings, "review settings"), "etag"),
		feedbackSettingsEtag: idOf(asRecord(feedbackSettings, "feedback settings"), "etag"),
		practiceSettingsEtag: idOf(asRecord(practiceSettings, "practice settings"), "etag"),
		schedule: idOf(schedule),
		setup: idOf(setup),
		source: sourceKey,
		team,
		teamAtProvider: atProvider.id,
		teamNameAtProvider: atProvider.name,
		teamProblem: finished.problemId,
		teamResult: finished.resultId,
		teamReview,
		trial: idOf(trial),
		turn: idOf(asRecord(turn, "turn")),
		user: ids.userId,
		version,
		workspace: workspace.slug,
	};
	return { ...base, secrets: { ...base.secrets, ...texts }, values, editor };
}

/** The same with an AI client of the owner, on a server that has the tools for one. An address finds the work here. */
export async function everyRecordWithClient() {
	const base = await everyRecord({ gitlab: GITLAB });
	const { owner } = base.people;
	const client = await AiClient.of(owner, base.workspace);
	const [grant] = asArray(await owner.json("GET", `${base.place}/mcp-grants`), "grants");
	// A submitted version names a team item. A trial takes its id in the item index.
	const { teams } = await client.read("list_team_projects");
	const [board] = asArray(asRecord(asArray(teams, "teams")[0], "team").items, "items");
	const trialBoardItem = asString(asRecord(board, "board").itemId, "team item");
	const values: Values = {
		...base.values,
		trialBoardItem,
		grant: idOf(asRecord(grant, "grant")),
		step: await storedStep(asString(base.values.teamReview, "team review")),
	};
	return { ...base, values, client };
}

/** A value of the same shape that nothing has. */
export function unknownLike(value: string): string {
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
