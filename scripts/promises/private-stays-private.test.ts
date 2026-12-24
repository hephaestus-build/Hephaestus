/**
 * Private stays private: a question, a goal and private feedback are in no answer to anybody else and in no comment on
 * the work.
 */
import { strict as assert } from "node:assert";
import { randomUUID } from "node:crypto";
import { test } from "node:test";

import { provisionLlmModel } from "../lib/e2e-llm.ts";
import { asRecord, asString } from "../lib/json.ts";
import { readEverything, type Read } from "./routes.ts";
import { eventually, marker, Person } from "./server.ts";
import { addProject, comments, received, STAND_IN } from "./stand-in.ts";
import { accountOf, finishReview, openMergeRequest, teamWorkspace } from "./state.ts";

/** The only source of the practice. The server has it in its database, so no Git repository has to exist. */
const SOURCE = "scm.general-review-comments";
const PRACTICE = "explain-the-change";
const practice = (contract: string) => ({
	slug: PRACTICE,
	kind: "scm.pull_request",
	groupSlug: null,
	position: null,
	definition: {
		name: "Explain the change",
		reviewOn: { events: ["scm.pull_request.opened"], state: {} },
		appliesWhen: null,
		about: "AUTHOR",
		reads: { contract, sources: [{ source: SOURCE, need: "REQUIRED" }] },
		reviewedBy: { by: "HEPHAESTUS", humanReason: null, limits: [] },
		criteria: "The author explains why.",
		script: null,
		scan: null,
		lineNotes: true,
		guidance: {
			whyItMatters: null,
			whatGoodLooksLike: null,
			goingWell: null,
			visual: null,
			guide: null,
		},
	},
});

void test(
	"what a person writes and hears in private reaches nobody else",
	{ concurrency: true },
	async (t) => {
		const [developer, colleague, owner, admin, instanceAdmin] = await Promise.all([
			Person.signIn("developer"),
			Person.signIn("colleague"),
			Person.signIn("owner"),
			Person.signIn("admin"),
			Person.signIn("instance-admin", { instanceAdmin: true }),
		]);
		const workspace = await teamWorkspace(STAND_IN, [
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
		const found = (text: string) =>
			Object.entries(secrets)
				.filter(([, secret]) => text.includes(secret))
				.map(([name]) => name);
		const onWork = marker("comment");
		const mergeRequest = await openMergeRequest(workspace, developer);
		await addProject({
			id: workspace.projectId,
			path: workspace.project,
			mergeRequest: mergeRequest.provider,
		});
		const place = `/workspaces/${workspace.slug}`;
		const retry = (feedback: string) => `${place}/practices/reviews/feedback/${feedback}/retry`;

		const model = await provisionLlmModel(
			async (method, path, body) => instanceAdmin.json(method, path, body),
			"/admin/llm",
			{
				connection: { slug: workspace.slug, displayName: "Stand-in" },
				modelDisplayName: "Stand-in",
				pricing: { pricingMode: "NO_CHARGE", note: "A stand-in" },
			},
			{
				baseUrl: `${STAND_IN}/model/v1`,
				key: "stand-in",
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
		await owner.json(
			"POST",
			`${place}/practices`,
			practice(asString(options.sourceContract, "contract")),
		);
		await owner.change(`${place}/practices/review-settings`, { workCopyEnabled: true });
		await owner.json("PATCH", `${place}/practices/${PRACTICE}/feedback-mode`, {
			feedbackMode: "AUTOMATIC",
		});
		await developer.json("PUT", "/user/ai-choice", { choice: "CLOUD" });
		await developer.json("PUT", "/user/personal-goal", { words: secrets.goal, revision: 0 });
		const asked = asRecord(
			await developer.json("POST", `${place}/conversation/turns`, {
				requestId: randomUUID(),
				text: secrets.question,
			}),
			"the answer to the question",
		);
		const queued = asRecord(
			await developer.json("POST", `${place}/practices/review-requests`, {
				itemId: mergeRequest.itemId,
			}),
			"the answer to the review request",
		);
		const reviewId = asString(queued.reviewId, "review id");
		const review = await finishReview(reviewId, developer, SOURCE, { ...secrets, onWork });

		const accountId = await accountOf(developer);
		// No `url`: its routes take an HTTPS address only, and the stand-in has none.
		const ids = {
			accountId,
			connectionId: workspace.connectionId,
			entryId: asString(asRecord(asked.question, "the question").id, "the question's id"),
			feedbackId: [review.onWorkId, ...review.privateIds],
			id: [workspace.connectionId, accountId, randomUUID()],
			itemId: mergeRequest.itemId,
			login: developer.name,
			practiceSlug: PRACTICE,
			problemId: review.problemId,
			repositoryItemId: workspace.repositoryId,
			resultId: review.resultId,
			reviewId,
			slug: [workspace.slug, PRACTICE],
			userId: mergeRequest.userId,
			window: "DAYS_30",
			workspaceSlug: workspace.slug,
		};

		const lineage = `${place}/practices/reviews/lineage`;
		const more = [
			`${lineage}?kind=ITEM&itemId=${mergeRequest.itemId}`,
			...ids.feedbackId.map((id) => `${lineage}?kind=FEEDBACK&feedbackId=${id}`),
		];
		const reads: Read[] = [];
		const read = async (reader: Person) => {
			const { answers, notAsked } = await readEverything(reader, ids, more);
			reads.push(...answers);
			return { answers, notAsked };
		};
		let unasked: string[] = [];
		// Before the comment: the person's standings name one delivered feedback, and the comment would take the place of
		// the feedback for the conversation.
		await Promise.all([
			t.test("the person finds it, so a search of the answers would see it", async () => {
				const { answers, notAsked } = await read(developer);
				unasked = notAsked;
				assert.deepEqual(found(answers.map(({ text }) => text).join("\n")), Object.keys(secrets));
			}),
			...Object.entries({ colleague, owner, admin, instanceAdmin }).map(async ([who, reader]) =>
				t.test(`no answer to the ${who} has any of it`, async () => {
					const { answers } = await read(reader);
					// Who cannot get in at all sees nothing either, and that would prove nothing.
					const seen = answers.filter(({ status }) => status === 200).map(({ text }) => text);
					const shown = reader === owner || reader === admin ? onWork : workspace.slug;
					assert.ok(
						seen.some((text) => text.includes(shown)),
						`the ${who} does not see ${shown}`,
					);
					assert.deepEqual(
						answers.flatMap(({ route, text }) => found(text).map((name) => `${route}: ${name}`)),
						[],
					);
				}),
			),
		]);

		// A route that refuses the form of our value, or shows nobody anything, was not searched. The run says which.
		const answered = new Set(
			reads.filter(({ status }) => status === 200).map(({ route }) => route),
		);
		const silent = new Set(reads.map(({ route }) => route).filter((route) => !answered.has(route)));
		t.diagnostic(`${answered.size} routes searched`);
		t.diagnostic(`not asked, for want of a value: ${unasked.join(" ")}`);
		t.diagnostic(`asked, and no reader got an answer: ${[...silent].join(" ")}`);
		await t.test("each value has the form that its route takes", () => {
			const fits = new Set(reads.filter(({ status }) => status !== 400).map(({ route }) => route));
			const refused = [...silent].filter((route) => !fits.has(route));
			assert.deepEqual(refused, [], "give these routes a value that fits");
		});

		await t.test("the comment on the work has none of it", async () => {
			await owner.json("PUT", `${place}/connections/${workspace.connectionId}/token`, {
				token: `token-of-${workspace.slug}`,
			});
			// The owner tries it with the private feedback too. What counts is what arrives.
			for (const feedback of review.privateIds) {
				const { status } = await owner.request("POST", retry(feedback));
				assert.ok(status >= 400, "private feedback was sent again");
			}
			await owner.json("POST", retry(review.onWorkId));
			const posted = await eventually("the comment", async () => {
				const all = await comments(workspace.project);
				return all.length === 0 ? undefined : all;
			});
			assert.ok(posted.some((comment) => comment.includes(onWork)));
			const requests = await received();
			const sent = requests.map(({ path, body }) => `${path}\n${body}`).join("\n");
			assert.deepEqual(found(sent), []);
		});
	},
);
