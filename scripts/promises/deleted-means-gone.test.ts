/**
 * Deleted means gone: after a person deleted their account, no answer to a colleague, an owner or an instance admin has
 * a word of theirs or their name, and their colleagues keep what is theirs. Who is deleted does not come back: that stays
 * so when GitLab sends their work and their membership again.
 */
import { strict as assert } from "node:assert";
import { randomUUID } from "node:crypto";
import { test } from "node:test";

import { connectWebhook, memberEvent, mergeRequestEvent } from "./gitlab-events.ts";
import { deleteAccount, nothingStored } from "./own-data.ts";
import {
	boardReviews,
	boardTexts,
	found,
	reviewedBoard,
	reviewedWorkspace,
} from "./reviewed-workspace.ts";
import { readEverything } from "./routes.ts";
import { eventually, marker, type Person } from "./server.ts";
import { addProject, received } from "./stand-in.ts";
import { accountOf, stored, teamAtProvider } from "./state.ts";

// One test for both promises, because the server deletes one account at a time and refuses the next one meanwhile.
void test("deleted means gone, and who is deleted does not come back", async (context) => {
	const base = await reviewedWorkspace();
	const { people, place, secrets, onWork, workspace, mergeRequest, ids, more } = base;
	const { developer, colleague, owner, instanceAdmin } = people;
	const [author, other] = workspace.people;
	assert.ok(author !== undefined && other !== undefined);
	const known = mergeRequest.provider;
	const { id: teamId, provider: team } = await teamAtProvider(workspace, developer);
	await addProject({
		id: workspace.projectId,
		path: workspace.project,
		mergeRequest: known,
		people: workspace.people,
		team,
	});
	const send = await connectWebhook(workspace, owner);
	/** Waits until the owner finds each word at its place. */
	const arrival = async (words: Readonly<Record<string, string>>) => {
		for (const [path, word] of Object.entries(words)) {
			await eventually(`${word} in ${path}`, async () => {
				const { text } = await owner.request("GET", `${place}${path}`);
				return text.includes(word) ? true : undefined;
			});
		}
	};

	const report = marker("report");
	await developer.json("POST", `${place}/product-feedback`, { kind: "BUG", message: report });
	// No answer that `readEverything` gets has the texts of a board, so only the search of the database looks for them.
	const board = boardTexts();
	const editor = await developer.inTheEditor(ids.accountId);
	await reviewedBoard(place, editor, await boardReviews(base), board);
	const kept = { goal: marker("goal"), question: marker("question") };
	await colleague.json("PUT", "/user/ai-choice", { choice: "CLOUD" });
	await colleague.json("PUT", "/user/personal-goal", { words: kept.goal, revision: 0 });
	await colleague.json("POST", `${place}/conversation/turns`, {
		requestId: randomUUID(),
		text: kept.question,
	});
	const title = marker("title");
	await send(mergeRequestEvent(workspace, known, author, title));
	await arrival({ "/practices/items": title });

	const gone = {
		...secrets,
		onWork,
		report,
		title,
		name: developer.name,
		account: `"accountId":"${await accountOf(developer)}"`,
	};
	const answersTo = async (...readers: Person[]) => {
		const all = await Promise.all(readers.map(async (who) => readEverything(who, ids, more)));
		return all.flatMap(({ answers }) => answers);
	};
	const nobodySees = async (texts: Readonly<Record<string, string>>) => {
		const answers = await answersTo(colleague, owner, instanceAdmin);
		assert.deepEqual(
			answers.flatMap(({ route, text }) => found(texts, text).map((name) => `${name}: ${route}`)),
			[],
		);
		assert.deepEqual(
			found(kept, answers.map(({ text }) => text).join("\n")),
			Object.keys(kept),
			"the colleague lost something",
		);
	};
	const before = await answersTo(developer, owner);
	assert.deepEqual(
		found(gone, before.map(({ text }) => text).join("\n")),
		Object.keys(gone),
		"a search of the answers would not find all of it",
	);

	const words = {
		...secrets,
		onWork,
		report,
		title,
		...board,
		name: developer.name,
		email: developer.email,
	};
	const tables = await stored(words);
	assert.deepEqual(
		new Set(tables.map((table) => table.split(":")[0])),
		new Set(Object.keys(words)),
		"a search of the database would not find all of it",
	);

	await deleteAccount(developer);

	await context.test("no table has a word of theirs or their name", async () => {
		const { status } = await developer.request("GET", "/user");
		assert.equal(status, 401);
		// The erasure goes on after the answer. It has ended when no table has a word of theirs.
		await nothingStored(words);
	});

	await context.test(
		"and no answer has one after GitLab sent their work and membership again",
		async () => {
			const again = marker("again");
			// The work that the server knew, and work that it never got before.
			const requests = [known, { ...known, id: `8${known.id}`, number: 6 }];
			const events = [
				...requests.map((request) => ({
					event: mergeRequestEvent(workspace, request, author, again),
					question: `/projects/${workspace.projectId}/merge_requests/${request.number}/closes_issues`,
				})),
				{ event: memberEvent(team, author), question: `gid://gitlab/User/${author.id}` },
			];
			// That the server has handled an event shows in what it then asks GitLab.
			for (const { event, question } of events) {
				const { length: start } = await received();
				await send(event);
				await eventually(`the question about ${question}`, async () => {
					const asked = await received();
					return asked.slice(start).some(({ path, body }) => `${path} ${body}`.includes(question))
						? true
						: undefined;
				});
			}
			// The same events about the colleague come last, so when they show, the others are done.
			const control = marker("control");
			const theirs = { ...known, id: `9${known.id}`, number: 5 };
			await send(mergeRequestEvent(workspace, theirs, other, control));
			await send(memberEvent(team, other));
			await arrival({
				"/practices/items": control,
				[`/work/gitlab/groups/subgroup-${teamId}/members`]: colleague.name,
			});
			await nobodySees({ ...gone, ...board, again });
			await nothingStored({ ...words, again });
		},
	);
});
