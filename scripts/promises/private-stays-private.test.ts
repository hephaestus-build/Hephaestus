/**
 * Private stays private: a question, a goal, the result of a personal review and the feedback for a conversation are in
 * no answer to anybody else and in no comment on the work. The feedback on a practice page is in no comment either, and
 * only the owner and the admins of the workspace read it, on the two routes for feedback (ADR 0202). Secrets stay
 * secret: a saved key is in no answer at all. One test for both, because each reads every route as each of the same
 * people.
 */
import { strict as assert } from "node:assert";
import { test } from "node:test";

import { provisionLlmConnection } from "../lib/e2e-llm.ts";
import { found, reviewedWorkspace } from "./reviewed-workspace.ts";
import { readEverything, type Read } from "./routes.ts";
import { eventually, type Person } from "./server.ts";
import { comments, received, STAND_IN } from "./stand-in.ts";
import { listedReaders } from "./state.ts";
import { say } from "./work-session.ts";

void test(
	"what a person writes and hears in private reaches nobody else, admins read only the feedback on a practice page, and a saved key reaches nobody",
	{ concurrency: true },
	async (t) => {
		const base = await reviewedWorkspace();
		const { people, workspace, place, secrets, keys, onWork, review, ids, more } = base;
		const { developer, colleague, owner, admin, instanceAdmin } = people;
		const retry = (feedback: string) => `${place}/practices/reviews/feedback/${feedback}/retry`;

		const connection = `${place}/connections/${workspace.connectionId}`;
		await t.test("no answer to a request that saves a key has it", async () => {
			// An answer to a request that fails is an answer too.
			const wrong = await owner.request("PUT", `${connection}/token`, { token: [keys.token] });
			assert.equal(wrong.status, 400);
			const saved = await owner.request("PUT", `${connection}/token`, { token: keys.token });
			assert.ok(saved.status < 300, saved.text);
			await listedReaders(workspace);
			const answers = [wrong.text, saved.text, ...base.modelAnswers];
			await provisionLlmConnection(
				async (method, path, body) => {
					const answer = await owner.json(method, path, body);
					answers.push(JSON.stringify(answer));
					return answer;
				},
				`/workspaces/${workspace.slug}/llm`,
				{ slug: "own", displayName: "Own" },
				{
					baseUrl: `${STAND_IN}/model/v1`,
					key: keys.ownModel,
					model: "stand-in",
					protocol: "openai-completions",
					authMode: "BEARER",
				},
			);
			assert.deepEqual(found(keys, answers.join("\n")), []);
			const sent = await received();
			assert.deepEqual(
				found(keys, sent.map(({ authorization }) => authorization).join("\n")),
				Object.keys(keys),
				"the server does not use each key, so it may not have saved it",
			);
		});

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
				assert.deepEqual(
					found({ ...secrets, ...keys }, answers.map(({ text }) => text).join("\n")),
					Object.keys(secrets),
				);
			}),
			...Object.entries({ colleague, owner, admin, instanceAdmin }).map(async ([who, reader]) =>
				t.test(`the answers to the ${who} have only what this role reads`, async () => {
					const { answers } = await read(reader);
					// Who cannot get in at all sees nothing either, and that would prove nothing.
					const seen = answers.filter(({ status }) => status === 200).map(({ text }) => text);
					const readsFeedback = reader === owner || reader === admin;
					const shown = readsFeedback ? onWork : workspace.slug;
					assert.ok(
						seen.some((text) => text.includes(shown)),
						`the ${who} does not see ${shown}`,
					);
					// The places where this person saved a key.
					const here = "/workspaces/{workspaceSlug}";
					const saved = new Map([
						[owner, [`${here}/connections/{id}`, `${here}/llm/connections`]],
						[instanceAdmin, ["/admin/llm/connections"]],
					]);
					const got = new Set(
						answers.filter(({ status }) => status === 200).map(({ route }) => route),
					);
					assert.deepEqual(
						(saved.get(reader) ?? []).filter((route) => !got.has(route)),
						[],
					);
					const has = answers.flatMap(({ route, text }) =>
						found({ ...secrets, ...keys }, text).map((name) => `${route}: ${name}`),
					);
					const feedback = `${here}/practices/reviews/feedback`;
					assert.deepEqual(
						[...new Set(has)].toSorted(),
						readsFeedback
							? [`${feedback}/{feedbackId}: practicePage`, `${feedback}: practicePage`]
							: [],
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
			// The owner tries it with the feedback for the other places. What counts is what arrives.
			for (const feedback of review.privateIds) {
				const { status } = await owner.request("POST", retry(feedback));
				assert.ok(status >= 400, "feedback for another place was sent to the work");
			}
			await say(
				{
					workspaceId: workspace.id,
					itemId: ids.itemId,
					problemId: review.problemId,
					accountId: ids.accountId,
				},
				onWork,
			);
			const posted = await eventually("the comment", async () => {
				const all = await comments(workspace.project);
				return all.length === 0 ? undefined : all;
			});
			assert.ok(posted.some((comment) => comment.includes(onWork)));
			const requests = await received();
			const sent = requests.map(({ path, body }) => `${path}\n${body}`).join("\n");
			assert.deepEqual(found(secrets, sent), []);
		});
	},
);
