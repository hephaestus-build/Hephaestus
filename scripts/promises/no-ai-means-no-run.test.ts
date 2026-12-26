/**
 * "No AI" means that no agent runs: the server plans no answer to who chose it, and no review of their work, whoever
 * asks for it. Who has not chosen yet gets no answer either. The choice counts from the next request on, and it can be
 * taken back.
 *
 * This server runs no agent, so it shows what is planned. It does not show what happens to work that already waits.
 */
import { strict as assert } from "node:assert";
import { randomUUID } from "node:crypto";
import { test } from "node:test";

import { asRecord } from "../lib/json.ts";
import { reviewedWorkspace } from "./reviewed-workspace.ts";
import { marker, type Person } from "./server.ts";
import { addProject } from "./stand-in.ts";
import { openMergeRequest, runsIn, stored } from "./state.ts";

const choose = async (person: Person, choice: "NO_AI" | "CLOUD") =>
	person.json("PUT", "/user/ai-choice", { choice });

void test('"No AI" means that no agent runs', async () => {
	const { people, place, workspace } = await reviewedWorkspace();
	const { developer, colleague, owner } = people;
	// Each request needs work with no review in the last 15 minutes.
	const newWork = async (number: number) => {
		const mergeRequest = await openMergeRequest(workspace, developer, number);
		await addProject({
			id: workspace.projectId,
			path: workspace.project,
			mergeRequest: mergeRequest.provider,
			people: workspace.people,
		});
		return { itemId: mergeRequest.itemId };
	};
	/** How many runs `action` plans. This server plans one only for a question, so the status of a review counts instead. */
	const planned = async (action: () => Promise<unknown>) => {
		const before = await runsIn(workspace);
		await action();
		const after = await runsIn(workspace);
		return after - before;
	};
	const ask = async (person: Person, text = "What is next?") =>
		person.request("POST", `${place}/conversation/turns`, { requestId: randomUUID(), text });
	const isRefused = async (person: Person, text: string) => {
		const answer = await ask(person, text);
		assert.equal(answer.status, 409);
		assert.match(answer.text, /conversation-refused/u);
	};
	const requests = `${place}/practices/review-requests`;
	const work = await newWork(5);
	const requestReview = async (person: Person, item: typeof work) =>
		asRecord(await person.json("POST", requests, item), "the answer to the review request");
	/** Whether the review waits for an agent. */
	const waits = async ({ reviewId }: Readonly<Record<string, unknown>>) => {
		const review = await owner.json("GET", `${place}/practices/reviews/${String(reviewId)}`);
		return asRecord(review, "review").status === "QUEUED";
	};
	const refused = { asked: marker("asked"), unasked: marker("unasked") };

	await choose(developer, "NO_AI");
	const whileOff = await planned(async () => {
		await isRefused(developer, refused.asked);
		const own = await developer.request("POST", requests, work);
		assert.equal(own.status, 422);
		assert.match(own.text, /review\.refused\.own-ai-choice/u);
		// The owner is not told of the choice, but the review that they asked for has ended.
		const ofTheOwner = await requestReview(owner, work);
		assert.equal(await waits(ofTheOwner), false);
		// The colleague has made no choice yet.
		await isRefused(colleague, refused.unasked);
	});
	assert.equal(whileOff, 0);
	assert.deepEqual(await stored(refused), [], "a refused question was kept");

	// Their own question plans a run, and their own review waits for an agent, as soon as the choice allows it.
	await choose(colleague, "CLOUD");
	assert.equal(await planned(async () => ask(colleague)), 1);
	await choose(developer, "CLOUD");
	assert.equal(await planned(async () => ask(developer)), 1);
	assert.equal(await waits(await requestReview(developer, await newWork(6))), true);
});
