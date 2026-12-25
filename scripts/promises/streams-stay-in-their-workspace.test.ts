/**
 * Workspaces cannot see each other, also not in what the server sends by itself: a page that shows the sync of one
 * workspace hears nothing when something changes in another one.
 */
import { strict as assert } from "node:assert";
import { test } from "node:test";

import { startSync } from "./every-record.ts";
import { eventually, Person } from "./server.ts";
import { STAND_IN } from "./stand-in.ts";
import { join, teamWorkspace } from "./state.ts";

void test("the sync stream of a workspace says nothing about another one", async (t) => {
	const [owner, inBoth, otherOwner] = await Promise.all(
		["owner", "admin", "owner"].map(async (role) => Person.signIn(role)),
	);
	assert.ok(owner && inBoth && otherOwner);
	const own = await teamWorkspace(STAND_IN, [
		{ person: owner, role: "OWNER" },
		{ person: inBoth, role: "ADMIN" },
	]);
	const other = await teamWorkspace(STAND_IN, [{ person: otherOwner, role: "OWNER" }]);
	await join(other, inBoth, "ADMIN");

	const listen = async (person: Person, { slug }: typeof own) => {
		const { heard, stop } = await person.listen(`/workspaces/${slug}/sync/events`);
		t.after(stop);
		/** The connections that the stream named so far. */
		return () =>
			new Set([...heard().matchAll(/"connectionId":(?<id>\d+)/gu)].map(({ groups }) => groups?.id));
	};
	const [theOwner, theOneInBoth, theOtherOwner] = await Promise.all([
		listen(owner, own),
		listen(inBoth, own),
		listen(otherOwner, other),
	]);
	const changes = async (
		person: Person,
		workspace: typeof own,
		streams: readonly (typeof theOwner)[],
	) => {
		await startSync(person, workspace);
		await eventually(
			"the event of the workspace",
			async () => streams.every((named) => named().has(workspace.connectionId)) || undefined,
		);
	};

	// The own change comes after the other one, so an event of the other workspace would have arrived before it.
	await changes(otherOwner, other, [theOtherOwner]);
	await changes(owner, own, [theOwner, theOneInBoth]);
	assert.deepEqual([...theOwner()], [own.connectionId]);
	assert.deepEqual([...theOneInBoth()], [own.connectionId]);
	assert.deepEqual([...theOtherOwner()], [other.connectionId]);
});
