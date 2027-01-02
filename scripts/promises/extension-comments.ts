/** Run after extension/e2e/seed.sql. The browser reads the receipts of two real sends to the GitLab stand-in. */
import { strict as assert } from "node:assert";
import { Client } from "pg";
import { eventually, marker, Person } from "./server.ts";
import { globalSetup, globalTeardown } from "./setup.ts";
import { addProject, comments, STAND_IN } from "./stand-in.ts";
import { accountOf } from "./state.ts";
import { say } from "./work-session.ts";

const workspaceId = "20";
const project = "ext/demo";
const people = [
	{ id: "920002", username: "ext-author" },
	{ id: "920003", username: "ext-developer" },
];

const client = new Client();
try {
	await client.connect();
	const {
		rows: [connection],
	} = await client.query<{ id: string }>(
		"SELECT id FROM connection WHERE workspace_id = $1 AND server_url = $2 AND kind = 'GITLAB'",
		[workspaceId, STAND_IN],
	);
	assert.ok(connection, "Load the extension seed with the GitLab stand-in first");
	const admin = await Person.signInAs("e2e", true);
	const developer = await Person.signInAs("e2e-dev", false);
	await globalSetup();
	for (const [number, id, itemId, reader] of [
		[4, "920010", "920110", admin],
		[6, "920013", "920113", developer],
	] as const) {
		// The stand-in serves one merge request per project. Wait for its note before changing the project.
		await addProject({
			id: "920001",
			path: project,
			people,
			mergeRequest: { id, number, head: `e2e1${String(number).padStart(36, "0")}` },
		});
		if (number === 4) {
			await admin.json("PUT", `/workspaces/ext-e2e/connections/${connection.id}/token`, {
				token: marker("gitlab"),
			});
			// The token change invalidates the seed's proof that both public projects are readable.
			await client.query(
				`UPDATE gitlab.connected_project p SET repository_visibility_confirmed_at = now(),
				public_observation_at = now(), proof_connection_id = c.id, proof_access_generation = c.repository_access_generation
				FROM connection c WHERE p.connection_id = c.id AND c.id = $1`,
				[connection.id],
			);
		}
		const body = `E2E_MR${number}_BODY`;
		await say(
			{
				workspaceId,
				itemId,
				accountId: await accountOf(reader),
				problemId: `8f1e2026-000${number}-4e00-8000-000000000001`,
			},
			body,
		);
		const notes = await eventually(`comment on !${number}`, async () => {
			const posted = await comments(project);
			return posted.some((note) => note.includes(body)) ? posted : undefined;
		});
		assert.equal(notes.length, 1);
	}
} finally {
	globalTeardown();
	await client.end();
}
