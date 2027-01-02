/** One comment on its way to GitLab: a workspace with a comment to send, and a send that has begun and waits. */
import { asArray, asRecord } from "../lib/json.ts";
import { reviewedWorkspace } from "./reviewed-workspace.ts";
import { eventually } from "./server.ts";
import { comments, hold, isAbout, received, waiting } from "./stand-in.ts";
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
	};
};

export type Ready = Awaited<ReturnType<typeof readyToSend>>;

/** What the server has asked GitLab about the project. */
export const questions = async (project: string) => {
	const all = await received();
	return all.filter((request) => isAbout(project, request));
};

/** The session of the merge request decides to send the comment. */
export const begin = async ({ comment, text }: Ready) => say(comment, text);

/**
 * Begins to send the comment: the server then waits for GitLab. The session reads the merge request before it decides,
 * and GitLab answers that read. Before the server sends, it reads the merge request again, and that read waits.
 */
export const send = async ({ project, comment, text }: Ready) => {
	await say(comment, text, async () => hold(project, { afterRead: true }));
	await eventually("the read before the send", async () =>
		(await waiting(project)) > 0 ? true : undefined,
	);
};

/** The session says the comment, and the author of the work can read it there. */
export const sent = async (ready: Omit<Ready, "developer" | "workspace">) => {
	const { project, comment, text } = ready;
	await say(comment, text);
	await eventually(`the comment on ${project}`, async () => {
		const posted = await comments(project);
		return posted.some((note) => note.includes(text)) ? true : undefined;
	});
	await eventually("the end of the send", async () =>
		(await stateOf(ready)) === "SAID" ? true : undefined,
	);
};

/** What the author of the work and the admins read about the comment. A comment that was stopped has its reason there. */
export const stateOf = async ({
	owner,
	place,
	comment,
}: Pick<Ready, "owner" | "place" | "comment">) => {
	const plan = await owner.json(
		"GET",
		`${place}/practices/items/${comment.itemId}/feedback-deliveries`,
	);
	const [entry] = asArray(asRecord(plan, "plan").entries, "entries");
	const { state, reason } = asRecord(entry, "the planned comment");
	return state === "PLANNED" && typeof reason === "string" ? "STOPPED" : state;
};
