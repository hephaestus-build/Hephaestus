/** Signed out means out: a session that the person ended is refused at its next request. */
import { strict as assert } from "node:assert";
import { test } from "node:test";

import { readEverything } from "./routes.ts";
import { Person } from "./server.ts";
import { STAND_IN } from "./stand-in.ts";
import { accountOf, teamWorkspace } from "./state.ts";

void test("signed out means out", async () => {
	const [person, colleague] = await Promise.all([
		Person.signIn("traveller"),
		Person.signIn("colleague"),
	]);
	const workspace = await teamWorkspace(STAND_IN, [
		{ person, role: "OWNER" },
		{ person: colleague, role: "MEMBER" },
	]);
	const [browser, extension] = [await person.inAnotherBrowser(), await person.inTheExtension()];
	const editor = await person.inTheEditor(await accountOf(person));
	const here = `/workspaces/${workspace.slug}`;
	const statusOf = async (who: Person) => {
		const { status } = await who.request("GET", here);
		return status;
	};
	for (const session of [person, browser, extension.person, colleague]) {
		assert.equal(await statusOf(session), 200);
	}
	// The editor has an API of its own.
	const workspaces = await editor.request("GET", "/host/workspaces");
	assert.equal(workspaces.status, 200);

	await person.json("DELETE", "/user/sessions");

	const open = async (who: Person) => {
		const { answers } = await readEverything(who, { workspaceSlug: workspace.slug });
		return answers
			.filter(({ status }) => status !== 401)
			.map(({ route }) => route)
			.toSorted();
	};
	// Some reads, such as the list of sign-in providers, are open to everybody.
	const toEverybody = await open(Person.stranger());
	for (const session of [browser, extension.person]) {
		assert.deepEqual(await open(session), toEverybody);
	}
	assert.ok(toEverybody.length < 20, `${toEverybody.length} reads need no sign-in`);
	const workspacesAfter = await editor.request("GET", "/host/workspaces");
	assert.equal(workspacesAfter.status, 401);
	const renewal = await colleague.request("POST", "/auth/client/refresh", {
		refreshToken: extension.refreshToken,
	});
	assert.equal(renewal.status, 401);
	assert.equal(await statusOf(person), 200, "the browser in which the person did it stays");

	await person.json("POST", "/auth/logout");

	assert.equal(await statusOf(person), 401);
	assert.equal(await statusOf(colleague), 200);
});
