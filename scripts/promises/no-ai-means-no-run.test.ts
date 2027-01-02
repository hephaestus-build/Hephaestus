/**
 * "No AI" means that no agent runs: no model is asked for an answer to who chose it, and the server plans no review of
 * their work, whoever asks for it. Who has not chosen yet gets no answer either. The choice counts from the next request
 * on, and it can be taken back.
 *
 * The model of this server answers nothing, so this does not show what happens to an answer that is already being written.
 */
import { strict as assert } from "node:assert";
import { randomUUID } from "node:crypto";
import { test } from "node:test";

import { asRecord } from "../lib/json.ts";
import { reviewedWorkspace } from "./reviewed-workspace.ts";
import { eventually, marker, type Person } from "./server.ts";
import { addProject } from "./stand-in.ts";
import { callsIn, openMergeRequest, stored } from "./state.ts";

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
	/** Waits until the server allowed this number of calls for answers. The stand-in answers none of them. */
	const calls = async (expected: number) =>
		eventually(`call ${expected} for an answer`, async () =>
			(await callsIn(workspace)) === expected ? true : undefined,
		);
	const ask = async (person: Person, text = "What is next?") =>
		person.request("POST", `${place}/mentoring/conversations/main/turns`, {
			requestId: randomUUID(),
			text,
		});
	const isRefused = async (person: Person, text: string) => {
		const answer = await ask(person, text);
		assert.equal(answer.status, 409);
		assert.match(answer.text, /conversation-refused/u);
	};
	const requests = `${place}/practices/review-requests`;
	const work = await newWork(5);
	const requestReview = async (person: Person, item: typeof work) =>
		asRecord(await person.json("POST", requests, item), "the answer to the review request");
	/** Whether the server ended the review at once, with every practice withheld. A review that an agent takes ends later. */
	const isWithheld = async ({ reviewId }: Readonly<Record<string, unknown>>) => {
		const review = await owner.json("GET", `${place}/practices/reviews/${String(reviewId)}`);
		return asRecord(review, "review").status === "PARTIAL";
	};
	const refused = { asked: marker("asked"), unasked: marker("unasked") };

	// The question that the developer asked before.
	await calls(1);
	await choose(developer, "NO_AI");
	await isRefused(developer, refused.asked);
	const own = await developer.request("POST", requests, work);
	assert.equal(own.status, 422);
	assert.match(own.text, /review\.refused\.own-ai-choice/u);
	// The owner is not told of the choice, but the review that they asked for has ended.
	const ofTheOwner = await requestReview(owner, work);
	assert.equal(await isWithheld(ofTheOwner), true);
	// The colleague has made no choice yet.
	await isRefused(colleague, refused.unasked);
	assert.deepEqual(await stored(refused), [], "a refused question was kept");

	// Their own question asks the model, and their own review goes to an agent, as soon as the choice allows it.
	await choose(colleague, "CLOUD");
	const allowed = await ask(colleague);
	assert.equal(allowed.status, 200);
	// One more call, so the refused questions made none.
	await calls(2);
	await choose(developer, "CLOUD");
	const again = await ask(developer);
	assert.equal(again.status, 200);
	assert.equal(await isWithheld(await requestReview(developer, await newWork(6))), false);
});
