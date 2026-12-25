/** What two people of one workspace leave behind. Only one of them is deleted, so what the other left must stay. */
import { randomUUID } from "node:crypto";

import { asRecord, asString } from "../../lib/json.ts";
import type { everyRecord } from "../every-record.ts";
import { connectWebhook, memberEvent, mergeRequestEvent } from "../gitlab-events.ts";
import { exportOf } from "../own-data.ts";
import { boardTexts, reviewed, reviewedBoard } from "../reviewed-workspace.ts";
import { eventually, marker, type Person } from "../server.ts";
import { addProject } from "../stand-in.ts";
import { accountOf, openMergeRequest, places } from "../state.ts";

type Workspace = Awaited<ReturnType<typeof everyRecord>>;

/** The markers of the person, their name, their address, and the number that GitLab knows them by. */
export type Traces = Record<string, string>;

interface Reviewed {
	onWorkId: string;
	privateIds: string[];
}

/** What both people do. Each text has a marker of its own. */
async function sameSteps(
	{ place, people, workspace, values }: Workspace,
	person: Person,
	review: Reviewed,
	decision: string,
): Promise<{ traces: Traces; decision: string }> {
	const texts = {
		report: marker("report"),
		answer: marker("answer"),
		note: marker("note"),
		teamQuestion: marker("teamquestion"),
		decision: marker("decision"),
	};
	const [onPage = ""] = review.privateIds;
	await person.json("PUT", "/product-feedback/sharing", { allowPublic: true, mention: true });
	await person.json("POST", `${place}/product-feedback`, { kind: "BUG", message: texts.report });
	await person.json("PUT", `${place}/practices/feedback/${onPage}/response`, {
		usefulness: "HELPFUL",
		comment: texts.answer,
	});
	const team = asString(values.team, "team");
	const decided = asRecord(
		await person.json("POST", `${place}/team-projects/${team}/decisions`, {
			problemId: values.teamProblem,
			state: "ACTED_ON",
			note: texts.note,
			supersedes: decision,
		}),
		"decision",
	);
	await person.json(
		"POST",
		`${place}/reviews/${asString(values.teamReview, "team review")}/discussion/questions`,
		{
			requestKey: randomUUID(),
			text: texts.teamQuestion,
		},
	);
	await person.json("POST", "/user/check-ins", {
		aboutGoal: true,
		localTime: "09:00",
		requestId: randomUUID(),
		timeZone: "Europe/Berlin",
		weekday: "MONDAY",
	});
	await person.json("POST", "/user/passkeys/registration-options");
	await people.owner.json(
		"POST",
		`${place}/practices/reviews/feedback/${review.onWorkId}/decisions`,
		{
			action: "WITHDRAW",
			note: texts.decision,
			reasonCode: "UNHELPFUL",
		},
	);
	const known = workspace.people.find(({ username }) => username === person.name);
	return {
		traces: {
			...texts,
			name: person.name,
			email: person.email,
			number: asString(known?.id, "the number at GitLab"),
		},
		decision: asString(decided.id, "the ID of the decision"),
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
	await colleague.json("PUT", "/user/personal-goal", { words: theirs.goal, revision: 0 });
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
		asString(base.values.ownBoardPractice, "the practice for boards"),
		theirs,
	);
	await owner.json(
		"PUT",
		`${place}/admin/team-projects/${asString(base.values.team, "team")}/members/${await accountOf(colleague)}`,
	);

	const first = await sameSteps(
		base,
		developer,
		base.review,
		asString(base.values.decision, "decision"),
	);
	const second = await sameSteps(base, colleague, review, first.decision);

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
	for (const { userId } of [base.mergeRequest, mergeRequest]) {
		const automation = `${place}/activity/people/${userId}/automation`;
		await owner.json("PATCH", `${automation}?treatAsAutomation=true`);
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
		removed: { ...secrets, onWork, title: titles.first, ...first.traces },
		other: { ...theirs, title: titles.second, ...second.traces },
	};
}
