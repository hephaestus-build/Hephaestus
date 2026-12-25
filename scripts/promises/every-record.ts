/** A reviewed workspace with one thing of each kind that a request can name. */
import { strict as assert } from "node:assert";
import { randomUUID } from "node:crypto";

import { asArray, asRecord, asString, parseJson } from "../lib/json.ts";
import { BOARD } from "./api-description.ts";
import {
	boardTexts,
	ownPractice,
	privateReviews,
	reviewedBoard,
	reviewedWorkspace,
} from "./reviewed-workspace.ts";
import type { Values } from "./routes.ts";
import { eventually } from "./server.ts";
import { STAND_IN } from "./stand-in.ts";
import { accountOf, finishTeamReview, teamAtProvider } from "./state.ts";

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

const PLAN = {
	name: "First release",
	goal: "Ship a first version that others can try.",
	startsOn: "2027-01-04",
	endsOn: "2027-02-14",
	timeZone: "Europe/Berlin",
	milestones: [{ key: "merged", name: "First change merged", date: "2027-01-15" }],
	moments: [],
};

export async function everyRecord() {
	const base = await reviewedWorkspace();
	const { place, ids, workspace, review } = base;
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
	const trial = await made("/practice-trials", {
		practiceSlug: ids.practiceSlug,
		itemId: ids.itemId,
	});
	const syncs = `${place}/connections/${workspace.connectionId}/sync/jobs`;
	// The server runs few syncs at a time, and the other tests start some too. A person may ask for 10 in an hour, and
	// each try counts, so few tries leave enough for the requests that follow.
	const job = await eventually(
		"the start of the sync",
		async () => {
			const { status, text } = await owner.request("POST", syncs, { type: "RECONCILIATION" });
			assert.ok(
				[200, 202, 503].includes(status),
				`the start of the sync answered ${status}: ${text}`,
			);
			return status === 503 ? undefined : asRecord(parseJson(text), "sync");
		},
		{ pause: 8000 },
	);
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
	const finished = await finishTeamReview(teamReview, developer, BOARD_SOURCE);
	const decision = await made(
		`/team-projects/${team}/decisions`,
		{ problemId: finished.problemId, state: "ACTED_ON", note: null, supersedes: null },
		developer,
	);
	const atProvider = await teamAtProvider(workspace, developer);

	for (const slug of [ids.practiceSlug, idOf(boardPractice, "slug")]) {
		await owner.json("PUT", `${place}/practices/${slug}/group`, { groupSlug: idOf(group, "slug") });
	}

	const planned = await made("/admin/mentoring-plans", { draft: PLAN });
	const plan = idOf(planned);
	// The reads of a member and of a version answer only for a published plan.
	await owner.json("PATCH", `${place}/admin/mentoring-plans/${plan}/status`, {
		revision: planned.revision,
		status: "PUBLISHED",
	});

	const reviewSettings = await owner.json("GET", `${place}/practices/review-settings`);
	const onboarding = await owner.json("GET", `${place}/onboarding/settings`);
	const draft = `draft-${workspace.id}`;
	const saved = asRecord(
		await owner.json("PUT", `${place}/practice-drafts/${draft}`, {
			files: { "practice.md": practiceFile(ids.contract) },
		}),
		"draft",
	);
	const values: Values = {
		account: ids.accountId,
		batch: idOf(batch),
		board: idOf(submitted, "itemId"),
		boardPractice: idOf(boardPractice, "slug"),
		connection: workspace.connectionId,
		contract: ids.contract,
		decision: idOf(decision),
		draft,
		draftVersion: idOf(saved, "versionId"),
		entry: ids.entryId,
		feedback: review.onWorkId,
		feedbackOnPage: review.privateIds[0] ?? "",
		group: idOf(group, "slug"),
		item: ids.itemId,
		job: idOf(job),
		joinToken: idOf(joinLink, "token"),
		label: atProvider.labelId,
		login: ids.login,
		message: finished.questionId,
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
		practiceVersion: asString(
			asRecord(practice.currentVersion, "version").id,
			"the id of the version",
		),
		problem: ids.problemId,
		project: workspace.project,
		repository: atProvider.repositoryId,
		repositoryItem: workspace.repositoryId,
		result: ids.resultId,
		review: ids.reviewId,
		reviewSettingsEtag: idOf(asRecord(reviewSettings, "review settings"), "etag"),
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
