/** What GitLab sends to the webhook that the server registered. */
import { strict as assert } from "node:assert";
import { randomUUID } from "node:crypto";

import { eventually, marker, type Person, SERVER_URL } from "./server.ts";
import { STAND_IN, webhookOf } from "./stand-in.ts";
import { listedReaders, type MergeRequest, missesItsWebhook, type TeamWorkspace } from "./state.ts";

type Member = TeamWorkspace["people"][number];

/** GitLab reports a change of a merge request that `author` opened. */
export const mergeRequestEvent = (
	{ project, projectId }: TeamWorkspace,
	{ id, number, head }: MergeRequest["provider"],
	author: Member,
	title: string,
) => {
	const now = new Date().toISOString();
	const address = `${STAND_IN}/${project}`;
	return {
		object_kind: "merge_request",
		event_type: "merge_request",
		user: { id: Number(author.id), username: author.username, name: author.username },
		project: {
			id: Number(projectId),
			name: "project",
			web_url: address,
			path_with_namespace: project,
			default_branch: "main",
			visibility_level: 0,
		},
		object_attributes: {
			id: Number(id),
			iid: number,
			author_id: Number(author.id),
			title,
			description: "",
			state: "opened",
			action: "update",
			draft: false,
			source_branch: "login",
			target_branch: "main",
			source_project_id: Number(projectId),
			target_project_id: Number(projectId),
			created_at: now,
			updated_at: now,
			url: `${address}/-/merge_requests/${number}`,
			last_commit: { id: head, message: "Work", title: "Work", timestamp: now },
			labels: [],
		},
		labels: [],
		changes: {},
	};
};

/** GitLab reports that `member` is in the team. */
export const memberEvent = (team: { id: string; path: string }, member: Member) => ({
	event_name: "user_add_to_group",
	group_id: Number(team.id),
	group_name: team.path.split("/")[1],
	group_path: team.path,
	user_id: Number(member.id),
	user_username: member.username,
	user_name: member.username,
	group_access: "Developer",
	created_at: new Date().toISOString(),
});

/**
 * Lets `owner` save a GitLab token, so that the server registers a webhook, and returns how GitLab sends an event to it.
 * The server handles the events of one webhook in their order.
 */
export async function connectWebhook(workspace: TeamWorkspace, owner: Person) {
	const connections = `/workspaces/${workspace.slug}/connections`;
	await missesItsWebhook(workspace);
	await owner.json("PUT", `${connections}/${workspace.connectionId}/token`, {
		token: marker("token"),
	});
	const webhook = await eventually("the webhook of the group", async () => {
		// The server accepts an event only when it has stored the webhook that it registered.
		const { text } = await owner.request("GET", connections);
		return text.includes("WEBHOOK_UNAVAILABLE") ? undefined : webhookOf(workspace.project);
	});
	await listedReaders(workspace);
	return async (event: Readonly<Record<string, unknown>>) => {
		const { status } = await fetch(`${SERVER_URL}${new URL(webhook.url).pathname}`, {
			method: "POST",
			headers: {
				"content-type": "application/json",
				"x-gitlab-event": event.object_kind === undefined ? "Member Hook" : "Merge Request Hook",
				"x-gitlab-event-uuid": randomUUID(),
				"x-gitlab-token": webhook.token,
			},
			body: JSON.stringify(event),
		});
		assert.equal(status, 202, "the server refused an event of its own webhook");
	};
}
