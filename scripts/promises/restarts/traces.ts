/** What two people of one workspace leave behind. Only one of them is deleted, so what the other left must stay. */
import { randomUUID } from "node:crypto";

import { asArray, asRecord, asString } from "../../lib/json.ts";
import type { everyRecord } from "../every-record.ts";
import { connectWebhook, memberEvent, mergeRequestEvent } from "../gitlab-events.ts";
import { exportOf } from "../own-data.ts";
import { boardTexts, reviewed, reviewedBoard } from "../reviewed-workspace.ts";
import { eventually, marker, type Person } from "../server.ts";
import { addProject } from "../stand-in.ts";
import { accountOf, openMergeRequest, places, storedRun, teamReviewRequest } from "../state.ts";

type Workspace = Awaited<ReturnType<typeof everyRecord>>;

/** The markers of the person, their name, their address, and the number that GitLab knows them by. */
export type Traces = Record<string, string>;

interface Reviewed {
	resultId: string;
	privateIds: string[];
}

/** What both people do. Each text has a marker of its own. */
async function sameSteps(
	{ place, workspace, values }: Workspace,
	person: Person,
	review: Reviewed,
): Promise<Traces> {
	const texts = {
		report: marker("report"),
		run: marker("run"),
		answer: marker("answer"),
		learningGoal: marker("learninggoal"),
		preference: marker("preference"),
		note: marker("note"),
	};
	const [onPage = ""] = review.privateIds;
	await person.json("PUT", "/product-feedback/sharing", { allowPublic: true, mention: true });
	await person.json("POST", `${place}/product-feedback`, { kind: "BUG", message: texts.report });
	await person.json("PUT", `${place}/practices/feedback/${onPage}/response`, {
		usefulness: "HELPFUL",
		comment: texts.answer,
	});
	await person.json("POST", "/user/mentor-profile/goals", { words: texts.learningGoal });
	await person.json("PUT", "/user/mentor-profile/preferences", { words: texts.preference });
	await person.json("POST", "/user/mentor-profile/notes", { text: texts.note });
	await storedRun(review.resultId, texts.run);
	await person.json(
		"PUT",
		`${place}/mentoring-plans/${asString(values.plan, "plan")}/milestones/${asString(values.milestone, "milestone")}`,
		{ status: "DONE", daysLater: 3 },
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
	const { place, people, workspace, secrets, onWork } = base;
	const { developer, colleague, owner } = people;

	const theirs = {
		question: marker("question"),
		goal: marker("goal"),
		result: marker("result"),
		practicePage: marker("page"),
		conversation: marker("conversation"),
		onWork: marker("comment"),
		...boardTexts(),
	};
	await colleague.json("PUT", "/user/ai-choice", { choice: "CLOUD" });
	await colleague.json("POST", "/user/mentor-profile/goals", { words: theirs.goal });
	await colleague.json("POST", `${place}/conversation/turns`, {
		requestId: randomUUID(),
		text: theirs.question,
	});
	const mergeRequest = await openMergeRequest(workspace, colleague, 6);
	const review = await reviewed(place, colleague, mergeRequest.itemId, theirs);
	const editor = await colleague.inTheEditor(await accountOf(colleague));
	await reviewedBoard(
		place,
		editor,
		asString(base.values.boardPractice, "the practice for boards"),
		theirs,
	);

	const first = await sameSteps(base, developer, base.review);
	const second = await sameSteps(base, colleague, review);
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
		await teamReviewRequest(asString(base.values.teamAtProvider, "team"), request);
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
			return found.has("control: public.issue.title") ? true : undefined;
		});
	};
	return {
		sendAgain,
		removed: { ...secrets, onWork, expected, title: titles.first, ...first },
		other: { ...theirs, title: titles.second, ...second },
	};
}
