/**
 * Workspaces cannot see each other: to the people of one workspace, a thing of another workspace is like a thing that
 * does not exist. The operations and their inputs come from the API description, so a new one is asked without a change
 * here.
 */
import { strict as assert } from "node:assert";
import { test } from "node:test";

import { asArray, asRecord, asString } from "../lib/json.ts";
import { requestFor, type Input, type Operation } from "./api-description.ts";
import { everyRecordWithClient, unknownLike } from "./every-record.ts";
import { tellsApart, type Pair, type Values } from "./routes.ts";
import { Person } from "./server.ts";
import { joinWithAccess, makeRunReadable } from "./state.ts";
import { inAWorkspace, inputs, keyOf, NO_CONTROL, unnamedInputs } from "./workspace-inputs.ts";

const HERE = "/workspaces/{workspaceSlug}";

/** Refusals that look like one of the form, and still say that the workspace does not have the thing. */
const REFUSED_BY_THE_THING = [
	'POST /workspaces/{workspaceSlug}/connections body connectionId: 400 {"detail":"Choose a disconnected connection in this workspace."',
	"PATCH /workspaces/{workspaceSlug}/practice-drafts/{practiceSlug}/state body expectedVersionId",
	"PATCH /workspaces/{workspaceSlug}/practices/{practiceSlug} body expectedVersionId",
	"PATCH /workspaces/{workspaceSlug}/admin/review-settings body generatedPaths",
	"PATCH /workspaces/{workspaceSlug}/admin/review-settings body reviewScope",
	"POST /workspaces/{workspaceSlug}/learning/entries body content.place.itemId",
	"POST /workspaces/{workspaceSlug}/learning/entries body helpsWith",
	"PUT /workspaces/{workspaceSlug}/learning/entries/{key}/draft body content.place.itemId",
	"PUT /workspaces/{workspaceSlug}/learning/entries/{key}/helped-by body from",
	"PUT /workspaces/{workspaceSlug}/learning/entries/{key}/helped-by body to",
	"PUT /workspaces/{workspaceSlug}/learning/entries/{key}/helps-with body from",
	"PUT /workspaces/{workspaceSlug}/learning/entries/{key}/helps-with body to",
	"PUT /workspaces/{workspaceSlug}/learning/outcomes/order body from",
	"PUT /workspaces/{workspaceSlug}/learning/outcomes/order body to",
	'PUT /workspaces/{workspaceSlug}/plans/goals/{id} path id: 409 {"status":409,"title":"Conflict"',
	"POST /workspaces/{workspaceSlug}/practice-trials body itemUrl",
	"POST /workspaces/{workspaceSlug}/calibration/test-cases body trial.itemUrl",
	'PATCH /workspaces/{workspaceSlug}/conversations/{id} path id: 409 {"status":409,"title":"Conflict"',
	'POST /workspaces/{workspaceSlug}/conversation/turns body parentEntryId: 409 {"status":409,"title":"Conflict"',
	'POST /workspaces/{workspaceSlug}/conversation/turns query conversation: 409 {"status":409,"title":"Conflict"',
	"POST /workspaces/{workspaceSlug}/host/reviews body practiceIds",
	"POST /workspaces/{workspaceSlug}/host/reviews body versionId",
	"PUT /workspaces/{workspaceSlug}/practice-drafts/{practiceSlug} body expectedVersionId",
	"PUT /workspaces/{workspaceSlug}/practice-groups/order body slugs",
	"POST /workspaces/{workspaceSlug}/admin/review-settings/scope-preview body accountIds",
	"POST /workspaces/{workspaceSlug}/admin/review-settings/scope-preview body selectedRepositories.repositoryItemId",
	"PUT /workspaces/{workspaceSlug}/admin/plans/programs/{programId}/audience body accountIds",
	"PUT /workspaces/{workspaceSlug}/admin/plans/programs/{programId}/contact body accountId",
	"PUT /workspaces/{workspaceSlug}/onboarding/settings body requiredConnectionIds",
];

/** Inputs that name no thing, but need the current value, or the server refuses the request before it reads the rest. */
const NEEDS: Readonly<Record<string, string>> = {
	[`PATCH ${HERE}/admin/review-settings header If-Match`]: "reviewSettingsEtag",
	[`PATCH ${HERE}/practice-settings header If-Match`]: "practiceSettingsEtag",
	[`PUT ${HERE}/onboarding/settings body revision`]: "onboardingRevision",
};

/** Things that only the owner who saved them finds, and no other owner of the workspace. */
const OF_ONE_OWNER = new Set(["caseRef", "comparisonId", "goal", "testCase"]);

/** Whether a request about `about` also names a thing of one owner. */
const namesThingOfOneOwner = ({ name }: Operation, about: Input) =>
	[...inputs.values()].some(
		({ operation, input, kind }) =>
			operation.name === name && input.name !== about.name && OF_ONE_OWNER.has(kind),
	);

const valueOf = (values: Values, operation: Operation, input: Input) => {
	const kind = inputs.get(keyOf(operation, input))?.kind ?? NEEDS[keyOf(operation, input)];
	const value = values[kind ?? ""];
	assert.ok(kind === undefined || value !== undefined, `the workspace has no ${kind ?? ""}`);
	return value;
};

/** Who of the workspace may use the operation at all. A refusal of the person would hide the answer. */
const actorOf =
	(one: Awaited<ReturnType<typeof everyRecordWithClient>>) =>
	({ route }: Operation) => {
		if (route.startsWith(`${HERE}/host/`)) {
			return one.editor;
		}
		if (route.endsWith("/members/owner") || route.includes("/provider-resource-cleanup/{")) {
			return one.people.instanceAdmin;
		}
		return /\/(?:conversations?|mentor|discussion|practice-profile|own-trace|my-reviews|practices\/feedback|practices\/results|\{workspaceSlug\}\/reviews)(?:\/|$)/u.test(
			route,
		) && !route.includes("/admin/")
			? one.people.developer
			: one.people.owner;
	};

/** One more owner of each of `workspaces`, who reads the same there as the first one. */
async function ownerOf(workspaces: readonly Workspace["workspace"][]): Promise<Person> {
	const owner = await Person.signIn("owner");
	await joinWithAccess(workspaces, owner, "OWNER");
	for (const workspace of workspaces) {
		await owner.json("GET", `/workspaces/${workspace.slug}`);
	}
	return owner;
}

const unknownFor = (values: Values): Values =>
	Object.fromEntries(Object.entries(values).map(([kind, value]) => [kind, unknownLike(value)]));

/** `owner` asks for more than one person may start, so more owners of the `workspaces` of that owner ask the rest. */
const ask = async (
	pairs: readonly Pair[],
	who: ReturnType<typeof actorOf>,
	{ owner, workspaces }: { owner: Person; workspaces: readonly Workspace["workspace"][] },
) => {
	const people = Map.groupBy(pairs, ({ operation }) => who(operation));
	const answers = await Promise.all(
		[...people].map(async ([person, theirPairs]) =>
			tellsApart(
				person,
				theirPairs,
				person === owner ? async () => ownerOf(workspaces) : undefined,
			),
		),
	);
	return {
		different: answers.flatMap(({ different }) => different),
		hidden: answers.flatMap(({ hidden }) => hidden),
	};
};

type Workspace = Awaited<ReturnType<typeof everyRecordWithClient>>;

/** A refusal or a page of expired evidence could hide a broken isolation check. */
async function readableRuns(home: Workspace) {
	const {
		people: { developer, owner },
		place,
		values,
	} = home;
	const workReview = asString(values.workReview, "work review");
	const workRun = asString(values.workRun, "work run");
	const runTarget = asString(values.runTarget, "run target");
	const review = asString(values.review, "developer's review");
	const personalRun = asString(values.personalRun, "developer's run");
	await makeRunReadable(home.workspace, developer, home.runs.own);
	await makeRunReadable(home.workspace, owner, home.runs.operational);
	const page = asRecord(await owner.json("GET", `${place}/runs?reviewId=${workReview}`), "runs");
	assert.ok(asArray(page.content, "runs").some((row) => asRecord(row, "run").run === workRun));
	const personal = `${place}/my-reviews/${review}/runs/${personalRun}`;
	const operational = `${place}/runs/${workRun}`;
	assert.equal(
		asRecord(await developer.json("GET", `${personal}/page`), "page").availability,
		"available",
	);
	for (const [reader, route, { detail, text }] of [
		[owner, operational, home.runs.operational],
		[developer, personal, home.runs.own],
	] as const) {
		const events = asRecord(await reader.json("GET", `${route}/events`), "events");
		assert.ok(
			asArray(events.content, "events").some((row) => asRecord(row, "event").detailId === detail),
		);
		const step = asRecord(await reader.json("GET", `${route}/steps/${detail}`), "step");
		assert.equal(step.state, "available");
		assert.equal(step.value, text);
	}
	const evidence = asRecord(
		await owner.json("GET", `${operational}/evidence/${runTarget}`),
		"evidence",
	);
	assert.equal(evidence.state, "available");
	assert.notEqual(asString(evidence.value, "evidence value"), "");
}

/** What a read finds where the thing that the isolation probes name has nothing to show. */
function controlFor({ route }: Operation, kind: string, values: Values): Values {
	// Only a connection to GitHub answers there. The connection of the workspace is to GitLab.
	if (kind === "connection" && route === `${HERE}/connections/{connectionId}/repositories`) {
		return { connection: values.reconnect ?? "" };
	}
	// The developer asked in the main conversation. The probes use their second one, which is empty.
	if (kind === "conversation" && route === `${HERE}/conversation/entries`) {
		return { conversation: "main" };
	}
	return {};
}

const deletions = [
	`DELETE ${HERE}/llm/models/{id} path id`,
	`DELETE ${HERE}/mcp-grants/{grantId} path grantId`,
	`DELETE ${HERE}/practices/review-schedules/{scheduleId} path scheduleId`,
].map((key) => {
	const target = inputs.get(key);
	assert.ok(target, key);
	return target;
});

async function recordsOf(home: Workspace, expected: "present" | "absent") {
	return Promise.all(
		deletions.map(async ({ operation, kind }) => {
			const collection = operation.route.slice(HERE.length, operation.route.lastIndexOf("/"));
			const rows = asArray(
				await home.people.owner.json("GET", home.place + collection),
				collection,
			);
			const record = rows.find((row) => String(asRecord(row, collection).id) === home.values[kind]);
			assert.equal(
				record !== undefined,
				expected === "present",
				`${collection}: expected ${kind} to be ${expected}`,
			);
			return record;
		}),
	);
}

async function deleteOwnRecords(home: Workspace) {
	await Promise.all(
		deletions.map(async ({ operation, input }) => {
			const request = requestFor(operation, (one) => valueOf(home.values, operation, one), input);
			await home.people.owner.json(operation.method, request.at, request.body, request.headers);
		}),
	);
}

void test("workspaces cannot see each other", async (t) => {
	// The test asks nothing about such an input. `vp run gate:promise-inputs` says so sooner.
	assert.deepEqual(unnamedInputs(inAWorkspace), []);
	const [other, own] = await Promise.all([everyRecordWithClient(), everyRecordWithClient()]);
	await Promise.all([readableRuns(own), readableRuns(other)]);
	const before = await recordsOf(other, "present");
	const theirs = other.values;
	const unknown = unknownFor(theirs);

	await t.test("their workspace is like one that does not exist", async () => {
		// The owner asks below, and one person may start only so much work in ten minutes.
		const secondOwner = await ownerOf([own.workspace]);
		const pairs = inAWorkspace.map((operation) => ({
			operation,
			first: theirs,
			second: unknown,
			valueOf,
		}));
		t.diagnostic(`${pairs.length} operations on their workspace`);
		const { different, hidden } = await ask(
			pairs,
			({ route }) => (route.startsWith(`${HERE}/host/`) ? own.editor : secondOwner),
			{ owner: secondOwner, workspaces: [own.workspace] },
		);
		assert.deepEqual(different, []);
		assert.deepEqual(hidden, []);
	});

	const findsNothingOf = async (
		foreign: Workspace,
		home: Workspace,
		workspaces: readonly Workspace["workspace"][],
	) => {
		const unknownThings = unknownFor(foreign.values);
		const things = [...inputs.values()].filter(({ kind }) => kind !== "workspace");
		const pairs = things.map(({ operation, input, kind }) => ({
			operation,
			input,
			first: { ...home.values, [kind]: foreign.values[kind] ?? "" },
			second: { ...home.values, [kind]: unknownThings[kind] ?? "" },
			valueOf,
			onlyThisPerson: namesThingOfOneOwner(operation, input),
		}));
		t.diagnostic(`${pairs.length} inputs that name a thing`);
		const { different, hidden } = await ask(pairs, actorOf(home), {
			owner: home.people.owner,
			workspaces,
		});
		assert.deepEqual(different, []);
		assert.deepEqual(
			REFUSED_BY_THE_THING.filter((about) => !hidden.some((entry) => entry.startsWith(about))),
			[],
			"the server no longer refuses these, so take them out of the list",
		);
		assert.deepEqual(
			hidden.filter((entry) => !REFUSED_BY_THE_THING.some((about) => entry.startsWith(about))),
			[],
			"the server refused these for another cause, so they show nothing",
		);
	};
	await t.test("in the own workspace, a thing of theirs is like one that nothing has", async () =>
		findsNothingOf(other, own, [own.workspace]),
	);

	assert.deepEqual(await recordsOf(other, "present"), before);

	await t.test(
		"to its own people, a thing of the workspace is not like one that nothing has",
		async () => {
			const reads = [...inputs].filter(([, { operation }]) => operation.method === "GET");
			const pairs = reads.map(([, { operation, input, kind }]) => ({
				operation,
				input,
				first: { ...theirs, ...controlFor(operation, kind, theirs) },
				second: { ...theirs, [kind]: unknown[kind] ?? "" },
				valueOf,
			}));
			const { different } = await ask(pairs, actorOf(other), {
				owner: other.people.owner,
				workspaces: [other.workspace],
			});
			const same = reads
				.map(([key]) => key)
				.filter((key) => !different.some((entry) => entry.startsWith(`${key}:`)));
			t.diagnostic(`${reads.length} inputs of a read, ${same.length} of them without a control`);
			const known = Object.values(NO_CONTROL);
			assert.deepEqual(
				reads.map(([key]) => key).filter((key) => known.some((pattern) => pattern.test(key))),
				same,
			);
		},
	);

	// Last, because these people are no strangers in the own workspace from here on. The people of the own workspace
	// cannot ask again: they sent all these requests once, and some operations limit how often one person may ask.
	await t.test("so it is for people who belong to both workspaces", async () => {
		// They can also read the project of each at the provider, so only the workspace keeps the things apart.
		await joinWithAccess([own.workspace], other.people.owner, "OWNER");
		await joinWithAccess([own.workspace], other.people.developer, "MEMBER");
		await other.people.owner.json("GET", own.place);
		await other.people.developer.json("GET", own.place);
		const original = await recordsOf(own, "present");
		await findsNothingOf(own, other, [other.workspace, own.workspace]);
		assert.deepEqual(await recordsOf(own, "present"), original);
	});

	await t.test("each owner can delete the same records at home", async () => {
		await Promise.all(
			[own, other].map(async (home) => {
				await deleteOwnRecords(home);
				await recordsOf(home, "absent");
			}),
		);
	});
});
