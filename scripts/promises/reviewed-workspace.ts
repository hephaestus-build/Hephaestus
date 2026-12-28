/** The starting point of several promises: a team workspace in which one person has said and heard private things. */
import { randomUUID } from "node:crypto";

import { provisionLlmModel } from "../lib/e2e-llm.ts";
import { asRecord, asString } from "../lib/json.ts";
import { boardWith } from "./api-description.ts";
import { marker, Person } from "./server.ts";
import { addProject, STAND_IN } from "./stand-in.ts";
import {
	accountOf,
	finishBoardReview,
	finishReview,
	openMergeRequest,
	type ReviewTexts,
	teamWorkspace,
} from "./state.ts";

/** The only source of the practice. The server has it in its database, so no Git repository has to exist. */
const SOURCE = "scm.general-review-comments";
const KIND = "scm.pull_request";
const PRIVATE_BOARD_SOURCE = "design.work.elements";

/** What creates a practice of the workspace's own that reads `sources` of a `kind` of work. */
export const ownPractice = (
	contract: string,
	slug: string,
	kind: string,
	sources: readonly string[],
) => ({
	slug,
	kind,
	groupSlug: null,
	position: null,
	definition: {
		name: slug,
		reviewOn: { events: kind === KIND ? ["scm.pull_request.opened"] : [], state: {} },
		appliesWhen: null,
		about: kind === KIND ? "AUTHOR" : null,
		reads: { contract, sources: sources.map((source) => ({ source, need: "REQUIRED" })) },
		reviewedBy: { by: "HEPHAESTUS", humanReason: null, limits: [] },
		criteria: "The author explains why.",
		script: null,
		scan: null,
		lineNotes: kind === KIND,
		guidance: {
			whyItMatters: null,
			whatGoodLooksLike: null,
			goingWell: null,
			visual: null,
			guide: null,
		},
	},
});

/** `person` asks for a review of their work, and gets one with `texts`. */
export async function reviewed(place: string, person: Person, itemId: string, texts: ReviewTexts) {
	const queued = asRecord(
		await person.json("POST", `${place}/practices/review-requests`, { itemId }),
		"the answer to the review request",
	);
	const reviewId = asString(queued.reviewId, "review id");
	return { reviewId, ...(await finishReview(reviewId, person, SOURCE, texts)) };
}

/**
 * A developer, a colleague, an owner and an admin work in a new workspace. The developer has asked a question, written a
 * goal and got a review with feedback in each place. Each of `secrets` stands for one of those private texts.
 * `gitlab` is the address of its GitLab. Only the stand-in answers.
 */
export async function reviewedWorkspace({ gitlab = STAND_IN } = {}) {
	const [developer, colleague, owner, admin, instanceAdmin] = await Promise.all([
		Person.signIn("developer"),
		Person.signIn("colleague"),
		Person.signIn("owner"),
		Person.signIn("admin"),
		Person.signIn("instance-admin", { instanceAdmin: true }),
	]);
	const workspace = await teamWorkspace(gitlab, [
		{ person: developer, role: "MEMBER" },
		{ person: colleague, role: "MEMBER" },
		{ person: owner, role: "OWNER" },
		{ person: admin, role: "ADMIN" },
	]);
	const secrets = {
		question: marker("question"),
		goal: marker("goal"),
		result: marker("result"),
		practicePage: marker("page"),
		conversation: marker("conversation"),
	};
	const onWork = marker("comment");
	/** What the owner and the instance admin entrust to the server. */
	const keys = { model: marker("model"), ownModel: marker("own-model"), token: marker("token") };
	const mergeRequest = await openMergeRequest(workspace, developer);
	await addProject({
		id: workspace.projectId,
		path: workspace.project,
		mergeRequest: mergeRequest.provider,
		people: workspace.people,
	});
	const place = `/workspaces/${workspace.slug}`;
	const practiceSlug = `practice-${workspace.id}`;

	/** The answers to the requests that save the key of the instance's model. */
	const modelAnswers: string[] = [];
	const model = await provisionLlmModel(
		async (method, path, body) => {
			const answer = await instanceAdmin.json(method, path, body);
			modelAnswers.push(JSON.stringify(answer));
			return answer;
		},
		"/admin/llm",
		{
			connection: { slug: workspace.slug, displayName: "Stand-in" },
			modelDisplayName: "Stand-in",
			pricing: { pricingMode: "NO_CHARGE", note: "A stand-in" },
		},
		{
			baseUrl: `${STAND_IN}/model/v1`,
			key: keys.model,
			model: "stand-in",
			protocol: "openai-completions",
			authMode: "BEARER",
		},
	);
	await instanceAdmin.json("PATCH", `/admin/llm/models/${model}`, { operatedBy: "PROVIDER" });
	for (const purpose of ["CONVERSATION", "PRACTICE_REVIEW"]) {
		await owner.json("PUT", `${place}/model-assignments/${purpose}?dataHandlingTier=CLOUD`, {
			instanceModelId: model,
			enabled: true,
		});
	}
	const options = asRecord(
		await owner.json("GET", `${place}/practices/definition-options`),
		"definition options",
	);
	const contract = asString(options.sourceContract, "contract");
	await owner.json(
		"POST",
		`${place}/practices`,
		ownPractice(contract, practiceSlug, KIND, [SOURCE]),
	);
	await owner.change(`${place}/practice-settings`, { workCopyEnabled: true });
	await owner.json("PATCH", `${place}/practices/${practiceSlug}/feedback-mode`, {
		feedbackMode: "AUTOMATIC",
	});
	await developer.json("PUT", "/user/ai-choice", { choice: "CLOUD" });
	await developer.json("PUT", "/user/personal-goal", {
		words: secrets.goal,
		revision: 0,
		workspaceSlug: workspace.slug,
	});
	const asked = asRecord(
		await developer.json("POST", `${place}/conversation/turns`, {
			requestId: randomUUID(),
			text: secrets.question,
		}),
		"the answer to the question",
	);
	const { reviewId, ...review } = await reviewed(place, developer, mergeRequest.itemId, {
		...secrets,
		onWork,
	});

	const accountId = await accountOf(developer);
	// No `url`: the server finds work by its address only at an HTTPS server, which the stand-in is not.
	const ids = {
		accountId,
		connectionId: workspace.connectionId,
		contract,
		entryId: asString(asRecord(asked.question, "the question").id, "the question's id"),
		feedbackId: [review.onWorkId, ...review.privateIds],
		id: [workspace.connectionId, accountId, randomUUID()],
		itemId: mergeRequest.itemId,
		personId: accountId,
		login: developer.name,
		practiceSlug,
		problemId: review.problemId,
		repositoryItemId: workspace.repositoryId,
		resultId: review.resultId,
		reviewId,
		slug: [workspace.slug, practiceSlug],
		userId: mergeRequest.userId,
		workId: mergeRequest.workId,
		window: "DAYS_30",
		workspaceSlug: workspace.slug,
	};

	const lineage = `${place}/practices/reviews/lineage`;
	const more = [
		`${lineage}?kind=ITEM&itemId=${mergeRequest.itemId}`,
		...ids.feedbackId.map((id) => `${lineage}?kind=FEEDBACK&feedbackId=${id}`),
	];

	return {
		people: { developer, colleague, owner, admin, instanceAdmin },
		workspace,
		mergeRequest,
		place,
		secrets,
		keys,
		modelAnswers,
		onWork,
		review,
		ids,
		more,
	};
}

/** Lets the members ask for a private review of a board, and returns the ID of the practice for it. */
export async function privateReviews({
	place,
	people,
	ids,
	workspace,
}: Pick<Awaited<ReturnType<typeof reviewedWorkspace>>, "place" | "people" | "ids" | "workspace">) {
	await people.owner.json("PATCH", `${place}/features`, { teamMentorEnabled: true });
	const slug = `own-board-${workspace.id}`;
	const practice = asRecord(
		await people.owner.json(
			"POST",
			`${place}/practices`,
			ownPractice(ids.contract, slug, "design.board", [PRIVATE_BOARD_SOURCE]),
		),
		"practice",
	);
	return String(practice.id);
}

/** What a person wrote on a board that they captured for themselves, and what its review found. */
export const boardTexts = () => ({ board: marker("board"), boardResult: marker("boardresult") });

/** The person of `editor` captures a board and asks for its private review, and gets one with `texts`. */
export async function reviewedBoard(
	place: string,
	editor: Person,
	practice: string,
	texts: ReturnType<typeof boardTexts>,
) {
	const draft = {
		kind: "design.board",
		normalizer: "figma-selection/1",
		document: boardWith(texts.board),
		title: texts.board,
		sourceKey: randomUUID(),
		extent: "WHOLE_PAGE",
	};
	await editor.json("POST", `${place}/host/previews`, draft);
	const { versionId } = asRecord(
		await editor.json("POST", `${place}/host/submissions`, { ...draft, requestKey: randomUUID() }),
		"captured version",
	);
	const version = asString(versionId, "version id");
	const started = asRecord(
		await editor.json("POST", `${place}/host/reviews`, {
			versionId: version,
			practiceIds: [Number(practice)],
		}),
		"private review",
	);
	const review = asString(started.reviewId, "review id");
	await finishBoardReview(review, PRIVATE_BOARD_SOURCE, texts.boardResult);
	return { source: draft.sourceKey, version, review };
}

/** The names of the `secrets` that `text` has. */
export function found(secrets: Readonly<Record<string, string>>, text: string): string[] {
	return Object.entries(secrets)
		.filter(([, secret]) => text.includes(secret))
		.map(([name]) => name);
}
