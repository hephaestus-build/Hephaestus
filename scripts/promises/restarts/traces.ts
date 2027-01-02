/** What two people of one workspace leave behind. Only one of them is deleted, so what the other left must stay. */
import { randomUUID } from "node:crypto";

import { asArray, asRecord, asString } from "../../lib/json.ts";
import type { everyRecord } from "../every-record.ts";
import { connectWebhook, memberEvent, mergeRequestEvent } from "../gitlab-events.ts";
import { sent } from "../one-comment.ts";
import { exportOf } from "../own-data.ts";
import { boardTexts, reviewed, reviewedBoard } from "../reviewed-workspace.ts";
import { eventually, marker, type Person } from "../server.ts";
import { addProject } from "../stand-in.ts";
import { accountOf, listedReaders, openMergeRequest, places, storedRun } from "../state.ts";

type Workspace = Awaited<ReturnType<typeof everyRecord>>;

/** The markers of the person, their name, their address, and the number that GitLab knows them by. */
export type Traces = Record<string, string>;

interface Reviewed {
	itemId: string;
	resultId: string;
	problemId: string;
	feedbackId: string;
}

/** What both people do. Each text has a marker of its own. */
async function sameSteps(
	{ place, people, workspace, values }: Workspace,
	person: Person,
	review: Reviewed,
): Promise<Traces> {
	const texts = {
		comment: marker("comment"),
		run: marker("run"),
		answer: marker("answer"),
		laterGoal: marker("latergoal"),
		preference: marker("preference"),
		note: marker("note"),
	};
	// A person answers only feedback that they got.
	await sent({
		owner: people.owner,
		place,
		project: workspace.project,
		text: texts.comment,
		comment: {
			workspaceId: workspace.id,
			itemId: review.itemId,
			problemId: review.problemId,
			accountId: await accountOf(person),
		},
	});
	await person.json("PUT", `${place}/practices/feedback/${review.feedbackId}/response`, {
		usefulness: "HELPFUL",
		comment: texts.answer,
	});
	await person.json("POST", "/user/plans/goals", { words: texts.laterGoal });
	await person.json("PUT", "/user/profile/preferences", { words: texts.preference });
	await person.json("POST", "/user/profile/notes", { text: texts.note });
	await storedRun(review.resultId, texts.run);
	await person.json(
		"PUT",
		`${place}/plans/programs/${asString(values.program, "program")}/steps/${asString(values.step, "step")}`,
		{ status: "DONE", leftOut: false, daysLater: 3 },
	);
	await person.json("POST", "/user/passkeys/registration-options");
	const known = workspace.people.find(({ username }) => username === person.name);
	return {
		...texts,
		name: person.name,
		email: person.email,
		number: asString(known?.id, "the number at GitLab"),
	};
}

/** Lets GitLab send the work and the membership of the first person again, and waits until the server handled it. */
type SendAgain = (title: string) => Promise<void>;

export async function twoPeople(
	base: Workspace,
): Promise<{ removed: Traces; other: Traces; sendAgain: SendAgain }> {
	const { place, people, workspace, secrets } = base;
	const { developer, colleague, owner } = people;

	const theirs = {
		question: marker("question"),
		goal: marker("goal"),
		result: marker("result"),
		...boardTexts(),
	};
	await colleague.json("PUT", "/user/ai-choice", { choice: "CLOUD" });
	await colleague.json("POST", "/user/plans/goals", { words: theirs.goal });
	await colleague.json("POST", `${place}/mentoring/conversations/main/turns`, {
		requestId: randomUUID(),
		text: theirs.question,
	});
	const mergeRequest = await openMergeRequest(workspace, colleague, 6);
	const review = await reviewed(place, colleague, mergeRequest.itemId, theirs);
	const editor = await colleague.inTheEditor(await accountOf(colleague));
	await reviewedBoard(
		place,
		editor,
		asString(base.values.boardWorkflow, "the workflow for boards"),
		theirs,
	);

	await owner.json("PUT", `${place}/connections/${workspace.connectionId}/token`, {
		token: base.keys.token,
	});
	await listedReaders(workspace);
	const first = await sameSteps(base, developer, {
		...base.review,
		itemId: base.mergeRequest.itemId,
	});
	await addProject({
		id: workspace.projectId,
		path: workspace.project,
		mergeRequest: mergeRequest.provider,
		people: workspace.people,
	});
	const second = await sameSteps(base, colleague, { ...review, itemId: mergeRequest.itemId });
	// An admin writes about the work of the first person, so the words go with that work.
	const expected = marker("expected");
	const caseRef = asString(base.values.caseRef, "the saved case");
	await owner.json("PUT", `${place}/calibration/test-cases/${caseRef}/expectation`, {
		practiceVersion: asString(base.values.practiceVersion, "the version of the practice"),
		why: expected,
		revision: 0,
	});

	// What GitLab says about both.
	const team = {
		id: String(400_000_000 + Number(workspace.id)),
		path: `${workspace.slug}/team-${workspace.id}`,
	};
	await addProject({
		id: workspace.projectId,
		path: workspace.project,
		mergeRequest: base.mergeRequest.provider,
		people: workspace.people,
		team,
	});
	const send = await connectWebhook(workspace, owner);
	const titles = { first: marker("title"), second: marker("title") };
	const [author, other] = workspace.people;
	if (author === undefined || other === undefined) {
		throw new Error("the workspace has no two people");
	}
	await send(mergeRequestEvent(workspace, base.mergeRequest.provider, author, titles.first));
	await send(memberEvent(team, author));
	await send(memberEvent(team, other));
	await send(mergeRequestEvent(workspace, mergeRequest.provider, other, titles.second));
	await eventually("the title of the second merge request", async () => {
		const { text } = await owner.request("GET", `${place}/practices/items`);
		return text.includes(titles.second) ? true : undefined;
	});
	for (const request of [base.mergeRequest, mergeRequest]) {
		const { userId } = request;
		const account = `gitlab.account.${userId}`;
		const { content } = asRecord(await owner.json("GET", `${place}/people`), "people");
		const person = asArray(content, "people")
			.map((row) => asRecord(row, "person"))
			.find(({ accounts }) =>
				asArray(accounts, "accounts").some((row) => asRecord(row, "account").key === account),
			);
		const key = asString(person?.key, "person key");
		await owner.json("PATCH", `${place}/people/${key}/accounts/${account}`, { automated: true });
	}
	// One more copy of all this. Only the first person has one, because the removal ends the exports of a workspace.
	await exportOf(developer);
	const sendAgain = async (title: string) => {
		const known = base.mergeRequest.provider;
		// The work that the server knew, and work that it never got before.
		await send(mergeRequestEvent(workspace, known, author, title));
		const unknown = { ...known, id: `8${known.id}`, number: 7 };
		await send(mergeRequestEvent(workspace, unknown, author, title));
		await send(memberEvent(team, author));
		// The server handles the events in their order, so when the last one is there, the others are done.
		const control = marker("control");
		const last = { ...known, id: `9${known.id}`, number: 5 };
		await send(mergeRequestEvent(workspace, last, other, control));
		await eventually("the last merge request", async () => {
			const found = await places({ control });
			return found.has("control: gitlab.merge_request.title") ? true : undefined;
		});
	};
	return {
		sendAgain,
		removed: { ...secrets, expected, title: titles.first, ...first },
		other: { ...theirs, title: titles.second, ...second },
	};
}
