/** Strangers are refused: an event that GitHub did not sign changes nothing. */
import { strict as assert } from "node:assert";
import { createHmac, randomInt, randomUUID } from "node:crypto";
import { test } from "node:test";

import { asArray, asRecord } from "../lib/json.ts";
import { eventually, Person, SERVER_URL } from "./server.ts";
import { STAND_IN } from "./stand-in.ts";
import { teamWorkspace, useGitHubApp } from "./state.ts";

/** Sends "the GitHub App was removed", with the signature header that `sign` makes of the body. */
const sendRemoval = async (
	installation: number,
	sign: (body: string) => Record<string, string> = () => ({}),
) => {
	const body = JSON.stringify({
		action: "deleted",
		installation: {
			id: installation,
			app_id: 1,
			account: { id: installation, login: `org-${installation}`, type: "Organization" },
		},
		sender: { id: 1, login: "somebody", type: "User" },
	});
	const { status } = await fetch(`${SERVER_URL}/webhooks/github`, {
		method: "POST",
		headers: {
			"content-type": "application/json",
			"x-github-event": "installation",
			"x-github-delivery": randomUUID(),
			...sign(body),
		},
		body,
	});
	return status;
};
const signature = (key: string) => (body: string) => ({
	"x-hub-signature-256": `sha256=${createHmac("sha256", key).update(body).digest("hex")}`,
});

/** A workspace of its own, connected by an installation of the GitHub App. */
const connectedByApp = async (name: string) => {
	const owner = await Person.signIn(name);
	const workspace = await teamWorkspace(STAND_IN, [{ person: owner, role: "OWNER" }]);
	const installation = randomInt(1e8, 1e9);
	await useGitHubApp(workspace, installation);
	const isConnected = async () => {
		const answer = await owner.request("GET", `/workspaces/${workspace.slug}/connections`);
		// A workspace closes when its GitHub App is removed.
		if (answer.status === 404) {
			return false;
		}
		const all = asArray(JSON.parse(answer.text), "connections");
		return all.some((entry) => asRecord(entry, "connection").state === "ACTIVE");
	};
	assert.ok(await isConnected());
	return { installation, isConnected };
};

void test("an event that GitHub did not sign changes nothing", async () => {
	const secret = process.env.GITHUB_WEBHOOK_SECRET;
	assert.ok(
		secret !== undefined,
		"GITHUB_WEBHOOK_SECRET is the secret that the server of this suite has",
	);
	const [attacked, removed] = [await connectedByApp("attacked"), await connectedByApp("removed")];

	assert.equal(await sendRemoval(attacked.installation), 401);
	assert.equal(await sendRemoval(attacked.installation, signature("a guess")), 401);
	assert.equal(await sendRemoval(removed.installation, signature(secret)), 202);

	await eventually("the end of the connection that GitHub reported", async () => {
		const still = await removed.isConnected();
		return still ? undefined : true;
	});
	assert.ok(await attacked.isConnected());
});
