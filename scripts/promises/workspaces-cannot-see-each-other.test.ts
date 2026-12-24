/**
 * Workspaces cannot see each other: to the people of one workspace, a thing of another workspace is like a thing that
 * does not exist. The operations and their inputs come from the API description, so a new one is asked without a change
 * here.
 */
import { strict as assert } from "node:assert";
import { randomBytes, randomInt, randomUUID } from "node:crypto";
import { test } from "node:test";

import { inputsOf, OPERATIONS, type Input, type Operation } from "./api-description.ts";
import { everyRecord } from "./every-record.ts";
import { tellsApart, type Pair, type Values } from "./routes.ts";
import { named, NO_CONTROL } from "./workspace-inputs.ts";

const HERE = "/workspaces/{workspaceSlug}";

/** A value of the same shape that nothing has. */
function unknownLike(value: string): string {
	if (/^\d+$/u.test(value)) {
		return String(randomInt(1e12, 1e13));
	}
	if (/^[\w-]{43}$/u.test(value)) {
		return randomBytes(32).toString("base64url");
	}
	return /^[\da-f-]{36}$/u.test(value) ? randomUUID() : `none-${randomUUID().slice(0, 12)}`;
}

/** The operations of one workspace. An instance admin acts on every workspace, so those below `/admin` are not here. */
const inAWorkspace = OPERATIONS.filter(
	({ route }) =>
		!route.startsWith("/admin/") && /\{workspaceSlug\}|\/workspaces\/\{slug\}/u.test(route),
);
const keyOf = (operation: Operation, input: Input) => `${operation.name} ${input.in} ${input.name}`;
/** Each input that names a thing, with the kind of thing. */
const inputs = new Map(
	inAWorkspace.flatMap((operation) =>
		inputsOf(operation).flatMap((input) => {
			const { kind } = named(operation, input);
			return kind === undefined
				? []
				: [[keyOf(operation, input), { operation, input, kind }] as const];
		}),
	),
);

/** Refusals that look like one of the form, and still say that the workspace does not have the thing. */
const REFUSED_BY_THE_THING = [
	"PATCH /workspaces/{workspaceSlug}/practice-drafts/{practiceSlug}/state body expectedVersionId",
	"PATCH /workspaces/{workspaceSlug}/practices/{practiceSlug} body expectedVersionId",
	"PATCH /workspaces/{workspaceSlug}/practices/review-settings body generatedPaths",
	"PATCH /workspaces/{workspaceSlug}/practices/review-settings body reviewScope",
	"POST /workspaces/{workspaceSlug}/conversation/turns body anchors",
	"PATCH /workspaces/{workspaceSlug}/practice-groups/reorder body slugs",
	"POST /workspaces/{workspaceSlug}/practices/review-settings/scope-preview body accountIds",
	"POST /workspaces/{workspaceSlug}/practices/review-settings/scope-preview body selectedRepositories.repositoryItemId",
	"PUT /workspaces/{workspaceSlug}/onboarding/settings body requiredConnectionIds",
	"PUT /workspaces/{workspaceSlug}/practice-repository body repositoryItemId",
];

/** Inputs that name no thing, but need the current value, or the server refuses the request before it reads the rest. */
const NEEDS: Readonly<Record<string, string>> = {
	[`PATCH ${HERE}/practices/review-settings header If-Match`]: "reviewSettingsEtag",
	[`PUT ${HERE}/onboarding/settings body revision`]: "onboardingRevision",
	...Object.fromEntries(
		OPERATIONS.map(({ name }) => [`${name} body definition.reads.contract`, "contract"]),
	),
};

const valueOf = (values: Values, operation: Operation, input: Input) => {
	const kind = inputs.get(keyOf(operation, input))?.kind ?? NEEDS[keyOf(operation, input)];
	const value = values[kind ?? ""];
	assert.ok(kind === undefined || value !== undefined, `the workspace has no ${kind ?? ""}`);
	return value;
};

/** Who of the workspace may use the operation at all. A refusal of the person would hide the answer. */
const actorOf =
	(one: Awaited<ReturnType<typeof everyRecord>>) =>
	({ route }: Operation) => {
		if (route.startsWith(`${HERE}/host/`)) {
			return one.editor;
		}
		if (route.endsWith("/members/owner") || route.includes("/provider-resource-cleanup/{")) {
			return one.people.instanceAdmin;
		}
		return /\/(?:team-projects|conversation|discussion|practice-profile|own-trace|practices\/feedback|practices\/results|\{workspaceSlug\}\/reviews)(?:\/|$)/u.test(
			route,
		) && !route.includes("/admin/")
			? one.people.developer
			: one.people.owner;
	};

void test("workspaces cannot see each other", async (t) => {
	const [other, own] = await Promise.all([everyRecord(), everyRecord()]);
	const theirs = other.values;
	const unknown = Object.fromEntries(
		Object.entries(theirs).map(([kind, value]) => [kind, unknownLike(value)]),
	);
	const ask = async (pairs: readonly Pair[], who = actorOf(own)) => {
		const people = Map.groupBy(pairs, ({ operation }) => who(operation));
		const answers = await Promise.all(
			[...people].map(async ([person, theirPairs]) => tellsApart(person, theirPairs)),
		);
		return {
			different: answers.flatMap(({ different }) => different),
			hidden: answers.flatMap(({ hidden }) => hidden),
		};
	};

	await t.test("their workspace is like one that does not exist", async () => {
		const pairs = inAWorkspace.map((operation) => ({
			operation,
			// A join link lets in whoever has it, so theirs is not in this request.
			first: { ...theirs, joinToken: unknown.joinToken ?? "" },
			second: unknown,
			valueOf,
		}));
		t.diagnostic(`${pairs.length} operations on their workspace`);
		const { different, hidden } = await ask(pairs, ({ route }) =>
			route.startsWith(`${HERE}/host/`) ? own.editor : own.people.owner,
		);
		assert.deepEqual(different, []);
		assert.deepEqual(hidden, []);
	});

	await t.test("in the own workspace, a thing of theirs is like one that nothing has", async () => {
		const things = [...inputs.values()].filter(({ kind }) => kind !== "workspace");
		const pairs = things.map(({ operation, input, kind }) => ({
			operation,
			input,
			first: { ...own.values, [kind]: theirs[kind] ?? "" },
			second: { ...own.values, [kind]: unknown[kind] ?? "" },
			valueOf,
		}));
		t.diagnostic(`${pairs.length} inputs that name a thing`);
		const { different, hidden } = await ask(pairs);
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
	});

	await t.test(
		"to its own people, a thing of the workspace is not like one that nothing has",
		async () => {
			const reads = [...inputs].filter(([, { operation }]) => operation.method === "GET");
			const pairs = reads.map(([, { operation, input, kind }]) => ({
				operation,
				input,
				first: theirs,
				second: { ...theirs, [kind]: unknown[kind] ?? "" },
				valueOf,
			}));
			const { different } = await ask(pairs, actorOf(other));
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
});
