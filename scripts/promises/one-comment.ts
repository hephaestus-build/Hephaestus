/** One comment on its way to GitLab: a workspace with feedback to send, and a send that has begun and waits. */
import { asRecord } from "../lib/json.ts";
import { reviewedWorkspace } from "./reviewed-workspace.ts";
import { eventually } from "./server.ts";
import { hold, received } from "./stand-in.ts";
import { listedReaders } from "./state.ts";

/** A workspace that is connected and has one comment to send. */
export const readyToSend = async () => {
	const { people, workspace, place, keys, review } = await reviewedWorkspace();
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
		feedback: `${place}/practices/reviews/feedback/${review.onWorkId}`,
		/** Where the developer answers the feedback. */
		response: `${place}/practices/feedback/${review.onWorkId}/response`,
	};
};

export type Ready = Awaited<ReturnType<typeof readyToSend>>;

/** What the server has asked GitLab about the project. */
export const questions = async (project: string) => {
	const all = await received();
	return all.filter(({ path, body }) => `${decodeURIComponent(path)} ${body}`.includes(project));
};

/** Begins to send the comment: the server then waits for the answer to its first question to GitLab. */
export const send = async ({ owner, project, feedback }: Ready) => {
	const { length: before } = await questions(project);
	await hold(project);
	await owner.json("POST", `${feedback}/retry`);
	await eventually("the first question about the merge request", async () => {
		const { length } = await questions(project);
		return length > before ? true : undefined;
	});
};

/** The state of the feedback that the comment carries. */
export const stateOf = async ({ owner, feedback }: Ready) =>
	asRecord(await owner.json("GET", feedback), "feedback").state;
