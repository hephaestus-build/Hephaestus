/**
 * The Slack channels of a workspace stay in it: to the people of another workspace, also to an owner of both, its Slack
 * connection and its channels are like ones that do not exist.
 */
import { strict as assert } from "node:assert";
import { test } from "node:test";

import { unknownLike } from "./every-record.ts";
import { tellsApart, type Pair } from "./routes.ts";
import { Person } from "./server.ts";
import { connectSlack } from "./slack-workspace.ts";
import { STAND_IN } from "./stand-in.ts";
import { joinWithAccess, slackChannel, teamWorkspace } from "./state.ts";
import { inAWorkspace } from "./workspace-inputs.ts";

const operations = inAWorkspace.filter(({ route }) =>
	/\/connections\/\{connectionId\}\/(?:channels|opt-outs)(?:\/|$)/u.test(route),
);

const KINDS: Readonly<Record<string, string>> = {
	workspaceSlug: "workspace",
	connectionId: "connection",
	nativeId: "channel",
};

const valueOf: Pair["valueOf"] = (values, _operation, { name }) => values[KINDS[name] ?? ""];

async function withSlack() {
	const owner = await Person.signIn("owner");
	const workspace = await teamWorkspace(STAND_IN, [{ person: owner, role: "OWNER" }]);
	const { team } = await connectSlack(owner, `/workspaces/${workspace.slug}`);
	const values = { workspace: workspace.slug, ...(await slackChannel(workspace, team)) };
	const unknown = {
		...values,
		connection: unknownLike(values.connection),
		channel: `${values.channel}0`,
	};
	return { owner, workspace, values, unknown };
}

void test("the Slack channels of a workspace stay in it", async (t) => {
	const [own, other] = await Promise.all([withSlack(), withSlack()]);
	assert.ok(operations.length > 0);
	/** A pair for each operation and each of the two things that it names. */
	const pairsOf = (
		about: typeof operations,
		{ values: home }: typeof own,
		first: Readonly<Record<string, string>>,
		second: Readonly<Record<string, string>>,
	): Pair[] =>
		about.flatMap((operation) =>
			operation.parameters
				.filter(({ name, in: place }) => place === "path" && name !== "workspaceSlug")
				.map(({ name, in: place }) => {
					const kind = KINDS[name] ?? "";
					return {
						operation,
						input: { in: place, name },
						first: { ...home, [kind]: first[kind] ?? "" },
						second: { ...home, [kind]: second[kind] ?? "" },
						valueOf,
					};
				}),
		);

	const inBoth = await Person.signIn("owner");
	await joinWithAccess([own.workspace, other.workspace], inBoth, "OWNER");
	for (const [who, person] of [
		["an owner of another workspace", own.owner],
		["an owner of both workspaces", inBoth],
	] as const) {
		await t.test(`${who} finds them nowhere else`, async () => {
			// Also both at once: their channel in their connection, as it exists, asked for in the own workspace.
			const together = operations.map((operation) => ({
				operation,
				first: { ...other.values, workspace: own.values.workspace },
				second: { ...other.unknown, workspace: own.values.workspace },
				valueOf,
			}));
			const { different, hidden } = await tellsApart(person, [
				...pairsOf(operations, own, other.values, other.unknown),
				...together,
			]);
			assert.deepEqual(different, []);
			assert.deepEqual(hidden, []);
		});
	}

	await t.test("each owner of the workspace finds them", async () => {
		const reads = operations.filter(({ method }) => method === "GET");
		const pairs = pairsOf(reads, other, other.values, other.unknown);
		for (const person of [other.owner, inBoth]) {
			const { different } = await tellsApart(person, pairs);
			assert.equal(different.length, pairs.length, different.join("\n"));
			// The stand-in lists no channel to add, and each other read shows the thing.
			assert.deepEqual(
				different.filter((entry) => !entry.includes(": 200 ") && !entry.includes("/available")),
				[],
			);
		}
	});
});
