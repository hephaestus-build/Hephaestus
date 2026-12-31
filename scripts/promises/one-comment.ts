/** One comment on its way to GitLab: a workspace with a comment to send, and a send that has begun and waits. */
import { asArray, asRecord } from "../lib/json.ts";
import { reviewedWorkspace } from "./reviewed-workspace.ts";
import { eventually } from "./server.ts";
import { hold, received } from "./stand-in.ts";
import { listedReaders } from "./state.ts";
import { say } from "./work-session.ts";

/** A workspace that is connected and has one comment to send. */
export const readyToSend = async () => {
	const { people, workspace, place, keys, review, ids, onWork } = await reviewedWorkspace();
	const { developer, owner } = people;
	const { project } = workspace;
	await owner.json("PUT", `${place}/connections/${workspace.connectionId}/token`, {
		token: keys.token,
	});
	await listedReaders(workspace);
	return {
		developer,
		owner,
		workspace,
		place,
		project,
		text: onWork,
		comment: {
			workspaceId: workspace.id,
			itemId: ids.itemId,
			problemId: review.problemId,
			accountId: ids.accountId,
		},
		/** The feedback of an earlier release, and where the developer answers it. */
		earlier: review.onWorkId,
		response: `${place}/practices/feedback/${review.onWorkId}/response`,
	};
};

export type Ready = Awaited<ReturnType<typeof readyToSend>>;

/** What the server has asked GitLab about the project. */
export const questions = async (project: string) => {
	const all = await received();
	return all.filter(({ path, body }) => `${decodeURIComponent(path)} ${body}`.includes(project));
};

/** The session of the merge request decides to send the comment. */
export const begin = async ({ comment, text }: Ready) => say(comment, text);

/** Begins to send the comment: the server then waits for the answer to its first question to GitLab. */
export const send = async (ready: Ready) => {
	const { project } = ready;
	const { length: before } = await questions(project);
	await hold(project);
	await begin(ready);
	await eventually("the first question about the merge request", async () => {
		const { length } = await questions(project);
		return length > before ? true : undefined;
	});
};

/** What the author of the work and the admins read about the comment. A comment that was stopped has its reason there. */
export const stateOf = async ({ owner, place, comment }: Ready) => {
	const plan = await owner.json("GET", `${place}/practices/items/${comment.itemId}/feedback-plan`);
	const [entry] = asArray(asRecord(plan, "plan").entries, "entries");
	const { state, reason } = asRecord(entry, "the planned comment");
	return state === "PLANNED" && typeof reason === "string" ? "STOPPED" : state;
};
