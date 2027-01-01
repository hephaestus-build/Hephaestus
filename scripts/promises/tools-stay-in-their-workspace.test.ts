/**
 * Workspaces cannot see each other, also not through an AI client: a client that a person let into one workspace gets
 * nothing of another one, although the person works in both. The tools and their arguments come from the running server,
 * so a new tool is asked too. If it needs more than names, `prepared` adds it. A new text argument fails the test until
 * `NAMES` or `NAMES_NOTHING` has it.
 */
import { strict as assert } from "node:assert";
import { randomUUID } from "node:crypto";
import { test } from "node:test";

import { asArray, asRecord, asString } from "../lib/json.ts";
import { AiClient } from "./ai-client.ts";
import { inputsOf, type Input, type Operation } from "./api-description.ts";
import { everyRecordWithClient, unknownLike } from "./every-record.ts";
import { found } from "./reviewed-workspace.ts";
import { tellsApart, type Pair, type Values } from "./routes.ts";
import { eventually, Person } from "./server.ts";
import { join, listedReaders } from "./state.ts";

/** The kind of thing that an argument names, by its last name, or by the tool and this name. */
const NAMES: Readonly<Record<string, string>> = {
	caseRef: "caseRef",
	comparisonId: "comparisonId",
	practiceVersionIds: "practiceVersion",
	accountIds: "account",
	callId: "call",
	caseId: "testCase",
	practiceVersion: "practiceVersion",
	expectedVersionId: "practiceVersion",
	feedbackId: "feedback",
	resultId: "workResult",
	groupSlug: "group",
	itemId: "item",
	itemUrl: "address",
	practiceSlug: "practice",
	practiceVersionId: "practiceVersion",
	repositoryItemId: "repositoryItem",
	reviewId: "review",
	run: "workRun",
	slug: "practice",
	trialId: "trial",
	versionId: "draftVersion",
	// Not the case of `delete_practice_case`: only one of the two would still find it.
	"delete_test_case caseId": "testCase",
	"set_expected_answer caseId": "caseRef",
	"set_workflow_adoption id": "caseRef",
	"set_expected_answer practiceVersion": "practiceVersion",
	"get_review_call reviewId": "workReview",
	"get_run_evidence id": "runTarget",
	"get_run_step path": "workDetail",
	"list_reviews reviewId": "workReview",
	"preview_practice_reset slug": "adoptedPractice",
	"publish_practice expectedVersionId": "draftVersion",
	"publish_practice practiceSlug": "draft",
	"remove_practice_draft slug": "draft",
	"reset_practice slug": "adoptedPractice",
	"use_practice_version expectedVersionId": "draftVersion",
	"use_practice_version practiceSlug": "draft",
	"reset_practice expectedVersionId": "adoptedVersion",
	"get_practice_release slug": "adoptedPractice",
	"preview_practice_release slug": "adoptedPractice",
	"preview_practice_release practiceSlug": "adoptedPractice",
	"preview_practice_release expectedVersionId": "adoptedVersion",
	"accept_practice_release slug": "adoptedPractice",
	"accept_practice_release practiceSlug": "adoptedPractice",
	"accept_practice_release expectedVersionId": "adoptedVersion",
	"decline_practice_release slug": "adoptedPractice",
	"decline_practice_release expectedVersionId": "adoptedVersion",
	key: "learningEntry",
	"set_competency_look key": "competency",
	"set_competency_material key": "competency",
};

const NAMES_NOTHING: Readonly<Record<string, readonly string[]>> = {
	"A position in the caller's own list, which grants no access to a case.": [
		"list_practice_cases cursor",
		"list_test_cases cursor",
		"inspect_calibration cursor",
		"get_workflow_draft cursor",
		"get_workflow_graph cursor",
		"compare_workflow cursor",
		"get_workflow_adoption cursor",
		"list_workflow_adoptions cursor",
		"get_workflow_test_report cursor",
	],
	"A position in the version of the detail that the caller can read.": [
		"get_review cursor",
		"get_review_feedback cursor",
		"get_review_result cursor",
		"get_learning_draft cursor",
		"get_learning_entry cursor",
		"get_learning_release cursor",
		"get_learning_version cursor",
		"get_offered_learning cursor",
		"get_run_evidence cursor",
		"get_run_step cursor",
		"list_run_events after",
		"list_run_events cursor",
	],
	"The version of what the tool names, or of the settings of the client's own workspace.": [
		"etag",
		"offeredTag",
		"previewEtag",
		"resetEtag",
	],
	"A text of the request, or a name for something new.": [
		"files{}",
		"choices{}",
		"reset_practice reason",
		"preview_practice_release reason",
		"accept_practice_release reason",
		"baseBranches",
		"kind",
		"check_practice_files slug",
		"create_practice slug",
		"create_learning_entry key",
		"color",
		"fileName",
		"icon",
		"name",
		"page",
		"picture",
		"summary",
		"svg",
		"reason",
		"save_practice_case note",
		"set_expected_answer why",
		"edit_workflow ts",
		"requestKey",
		"text",
		"find",
		"replacement",
		"path",
		"source",
	],
	"The instance's catalog: every workspace has the same.": [
		"adopt_catalog_group slug",
		"adopt_catalog_practice slug",
		"preview_catalog_group slug",
		"preview_catalog_practice slug",
		"get_offered_learning key",
		"take_from_learning_catalog key",
	],
};

/** This is work that is left. */
const NOT_COVERED: Readonly<Record<string, readonly string[]>> = {
	"It saves a new version of a practice with this name, or a new practice if nothing has the name.":
		["save_practice_draft slug"],
	"No workspace here has a workflow of its own, so nothing has a version or a test of one.": [
		"workflow",
		"version",
		"from",
		"expectedVersion",
		"expectedActive",
		"expectationVersion",
		"practiceVersion",
		"practices{}",
		"cases",
		"runs",
		"sourceRun",
		"caseId",
	],
	"This suite does not open a workflow conversation.": ["conversationId"],
	"The server refuses a list with a key that the workspace lacks like every other wrong list.": [
		"create_learning_entry competencies",
		"set_competency_material from",
		"set_competency_material to",
		"set_competency_order from",
		"set_competency_order to",
		"set_material_competencies from",
		"set_material_competencies to",
	],
	"Only a contribution that a test judged has an expected answer of its own.": ["account", "role"],
};

/**
 * The evidence of the stored runs is gone. So a run has no events, and each step and target answers the same. No saved
 * case has an expected answer, and a workflow refuses such a case as it refuses one that nobody saved.
 */
const NO_CONTROL = [
	// The entry of this suite did not come from the catalog, so no newer text waits for it.
	"get_learning_release key",
	"get_run_evidence id",
	"get_run_step path",
	"list_run_events run",
	"set_workflow_adoption cases.id",
];

function kindOf(tool: Operation, input: Input): string | undefined {
	const last = input.name.split(".").at(-1) ?? "";
	const names = [`${tool.name} ${last}`, tool.name, last];
	const nothing = new Set(Object.values({ ...NAMES_NOTHING, ...NOT_COVERED }).flat());
	const known = names.find((name) => nothing.has(name) || name in NAMES);
	if (known === undefined) {
		throw new Error(`what does ${input.name} of the tool ${tool.name} name? Say it in this file`);
	}
	return nothing.has(known) ? undefined : NAMES[known];
}

/** The read that supplies each settings tag. */
const READ_OF_ETAG: Readonly<Record<string, string>> = {
	set_default_feedback_mode: "get_practice_settings",
	set_feedback_delivery: "get_feedback_settings",
};

const isRemoval = ({ name }: Operation) =>
	name.startsWith("remove_") ||
	["delete_learning_entry", "delete_practice_case", "delete_test_case"].includes(name);

/** Only who saved a case or started a trial has it, and an admin outside the team does not read the calls or runs of its review. */
const isForOnePerson = ({ name }: Operation) =>
	/case|comparison|trial|^try_|_call|_run_|expected_answer/u.test(name);

/** An update ends the version that other calls name, and a removal the thing, so they come last. */
const turnOf = (operation: Operation) =>
	isRemoval(operation) ? 2 : Number(operation.name === "update_practice");

type Caller = Pick<Person, "request">;
type Place = Awaited<ReturnType<typeof everyRecordWithClient>>;

/** A workspace runs one trial at a time, and only who started it may end it. */
const endTrial = async (person: Person, place: string, id: unknown) =>
	person.json("POST", `${place}/practices/reviews/${String(id)}/cancel`);

/** The client, which adds to a call what the tool needs besides the names, so that no call is refused for its form. */
async function prepared(
	client: AiClient,
	person: Person,
	place: Place,
	resetEtag: unknown,
): Promise<Caller> {
	const { values } = place;
	const { definition, etag: practiceTag } = await client.read("get_practice", {
		slug: values.practice,
	});
	const exported = await client.read("export_practice", { slug: values.practice });
	// The server answers a save of the same files with the version that has them, whatever version the call names.
	const files = asRecord(exported.files, "files");
	const changed = {
		...files,
		"practice.md": `${asString(files["practice.md"], "practice.md")}\nThe title says it too.\n`,
	};
	const { proposals } = await client.read("list_practice_proposals");
	const draft = asArray(proposals, "proposals")
		.map((row) => asRecord(row, "proposal"))
		.find((row) => row.slug === values.draft);
	assert.ok(draft);
	const more = async (name: string, given: Readonly<Record<string, unknown>>) => {
		if (name === "remove_practice") {
			return { etag: practiceTag };
		}
		if (name === "remove_practice_draft") {
			return { etag: draft.etag };
		}
		if (name === "save_practice_draft" && "expectedVersionId" in given) {
			return { slug: values.practice, files: changed };
		}
		if (name === "get_practice_release") {
			return { includeDeclined: true };
		}
		if (name === "accept_practice_release" || name === "decline_practice_release") {
			return { etag: '"old"' };
		}
		if ("etag" in given) {
			const { etag } = await client.read(READ_OF_ETAG[name] ?? "get_review_settings");
			return { etag };
		}
		if (name === "try_practice" || name === "save_practice_case" || name === "save_test_case") {
			return {
				...(name === "try_practice" && { waitSeconds: 0 }),
				...(!("itemId" in given || "itemUrl" in given) && { itemId: values.item }),
			};
		}
		return {
			...("definition" in given && { definition }),
			...(name === "create_practice" && { kind: "change" }),
			...("resetEtag" in given && { resetEtag }),
		};
	};
	return {
		request: async (method, name, body) => {
			const given = asRecord(body, name);
			const answer = await client.request(method, name, { ...given, ...(await more(name, given)) });
			if (name === "start_practice_comparison" && answer.status === 200) {
				await endTrial(
					person,
					place.place,
					/"trialIds":\["(?<id>[^"]+)"/u.exec(answer.text)?.groups?.id,
				);
			}
			if (name === "try_practice" && answer.status === 200) {
				await endTrial(person, place.place, /"id":"(?<id>[^"]+)"/u.exec(answer.text)?.groups?.id);
			}
			return answer;
		},
	};
}

/** Takes a practice of the catalog into use, and returns its name and the version that a reset names. */
async function adopt(client: AiClient) {
	const { practices } = await client.read("list_catalog_practices");
	const slug = asString(asRecord(asArray(practices, "catalog")[0], "practice").slug, "slug");
	const { previewEtag } = await client.read("preview_catalog_practice", { slug });
	await client.read("adopt_catalog_practice", { slug, previewEtag });
	const { resetEtag, expectedVersionId } = await client.read("preview_practice_reset", { slug });
	return { slug, resetEtag, expectedVersionId: asString(expectedVersionId, "version") };
}

/** Saves the work of the workspace as a test case, and returns its ID. */
const testCaseIn = async ({ client, values }: Place) => {
	const saved = await client.read("save_test_case", {
		practiceSlug: values.practice,
		practiceVersionId: values.practiceVersion,
		itemId: values.item,
	});
	return asString(saved.id, "test case");
};

void test("an AI client stays in its workspace", async (t) => {
	const [other, own] = await Promise.all([everyRecordWithClient(), everyRecordWithClient()]);
	/** Two people of the own workspace who also work in the other one, as an admin and as a member. */
	const inBoth = { admin: own.people.owner, member: own.people.admin };
	await join(other.workspace, inBoth.admin, "ADMIN");
	await join(other.workspace, inBoth.member, "MEMBER");
	/** A person may make only so many calls in a minute, so a second admin makes those that are not for one person. */
	const helpers = {
		admin: await Person.signIn("admin"),
		member: await Person.signIn("admin"),
		theirs: other.people.admin,
		watcher: await Person.signIn("admin"),
	};
	await join(own.workspace, helpers.admin, "ADMIN");
	await join(own.workspace, helpers.member, "ADMIN");
	await join(other.workspace, helpers.admin, "ADMIN");
	await join(other.workspace, helpers.member, "MEMBER");
	await join(other.workspace, helpers.watcher, "ADMIN");

	const theirs = other.client;
	const testCases = { theirs: await testCaseIn(other), own: await testCaseIn(own) };
	const adopted = await adopt(theirs);
	const theirValues: Values = {
		...other.values,
		testCase: testCases.theirs,
		adoptedPractice: adopted.slug,
		adoptedVersion: adopted.expectedVersionId,
	};
	// A trial starts only on work that its person can open at the provider.
	await listedReaders({
		id: other.workspace.id,
		people: own.workspace.people.filter(({ username }) => username === inBoth.admin.name),
	});
	// Only who started a trial may read it. So this one shows whether the workspace counts too.
	for (const { people, place, values } of [other, own]) {
		await endTrial(people.owner, place, values.trial);
	}
	const trial = asRecord(
		await inBoth.admin.json(
			"POST",
			`${other.place}/practice-trials`,
			{
				practiceSlug: other.values.practice,
				itemId: other.values.item,
			},
			{ "idempotency-key": randomUUID() },
		),
		"trial",
	);
	const tools = await theirs.tools();
	const named = tools.flatMap((operation) =>
		inputsOf(operation).flatMap((input) => {
			const kind = kindOf(operation, input);
			return kind === undefined ? [] : [{ operation, input, kind }];
		}),
	);
	t.diagnostic(`${tools.length} tools, ${named.length} arguments that name a thing`);
	const withoutAName = tools.filter(
		({ name }) => !named.some(({ operation }) => operation.name === name),
	);
	t.diagnostic(`without such an argument: ${withoutAName.map(({ name }) => name).join(", ")}`);
	const kinds = new Map(
		named.map(({ operation, input, kind }) => [`${operation.name} ${input.name}`, kind]),
	);
	/** One call that names a thing nothing has, and the same call with the thing of the other workspace. */
	const pairIn = (
		values: Values,
		{ operation, input, kind }: (typeof named)[number],
		things: Values = theirValues,
	): Pair => {
		const thing = things[kind];
		assert.ok(thing !== undefined, `the workspace has no ${kind}`);
		return {
			operation,
			input,
			first: { ...values, [kind]: unknownLike(thing) },
			second: { ...values, [kind]: thing },
			valueOf: (chosen, { name }, one) => chosen[kinds.get(`${name} ${one.name}`) ?? ""],
		};
	};
	/** What the reads show that need no argument. */
	const overview = async (client: AiClient) => {
		const reads = tools.filter(
			({ method, name, body }) =>
				method === "GET" && asArray(body?.required ?? [], name).length === 0,
		);
		const answers = await Promise.all(reads.map(async ({ name }) => client.request("GET", name)));
		assert.deepEqual(
			answers.filter(({ status }) => status !== 200),
			[],
		);
		// The queue says when it was read.
		return Object.fromEntries(
			answers.map(({ text }, at) => [
				reads[at]?.name ?? "",
				text.replaceAll(/"asOf":"[^"]*"/gu, ""),
			]),
		);
	};
	const marks = {
		practice: JSON.stringify(other.values.practice),
		draft: JSON.stringify(other.values.draft),
		group: JSON.stringify(other.values.group),
		project: JSON.stringify(other.workspace.project),
		review: JSON.stringify(other.values.review),
		person: JSON.stringify(other.people.colleague.name),
	};
	// The server ends the trial on its own, and the comparison below allows no change. Its own person asks, so that
	// the owner has calls left for the last part.
	const watcher = await AiClient.of(helpers.watcher, other.workspace);
	await eventually(
		"the end of all reviews of the other workspace",
		async () => {
			const { running, waiting } = await watcher.read("get_review_queue");
			return running === 0 && waiting === 0 ? true : undefined;
		},
		{ pause: 1000 },
	);
	const before = await overview(theirs);
	assert.deepEqual(
		found(marks, Object.values(before).join("\n")),
		Object.keys(marks),
		"a search would not find all",
	);

	for (const role of ["admin", "member"] as const) {
		const person = inBoth[role];
		await t.test(`it finds nothing of a workspace where its person is ${role}`, async () => {
			const client = await AiClient.of(person, own.workspace);
			assert.deepEqual(found(marks, Object.values(await overview(client)).join("\n")), []);
			const helper = await AiClient.of(helpers[role], own.workspace);
			for (const [asker, as, forOne] of [
				[client, person, true],
				[helper, helpers[role], false],
			] as const) {
				const { different, hidden } = await tellsApart(
					await prepared(asker, as, own, adopted.resetEtag),
					named
						.filter(({ operation }) => isForOnePerson(operation) === forOne)
						.map((one) =>
							pairIn(
								{
									...own.values,
									testCase: testCases.own,
									adoptedPractice: unknownLike(adopted.slug),
									adoptedVersion: unknownLike(adopted.expectedVersionId),
								},
								one,
								{ ...theirValues, trial: String(trial.id) },
							),
						),
				);
				assert.deepEqual(different, []);
				assert.deepEqual(hidden, []);
				assert.equal(await asker.statusAt(other.workspace), 401);
			}
			const after = await overview(theirs);
			// One tool at a time, because a report cuts long texts and would hide which one changed.
			for (const [name, text] of Object.entries(before)) {
				assert.equal(after[name], text, `a call changed what ${name} shows of the other workspace`);
			}
		});
	}

	await t.test("a workspace without its person is like one that does not exist", async () => {
		assert.equal(await theirs.statusAt(own.workspace), 404);
		assert.equal(await theirs.statusAt({ slug: "none" }), 404);
	});

	await t.test("a member lets no client in", async () => {
		await assert.rejects(AiClient.of(other.people.developer, other.workspace), /NOT_ADMIN/u);
	});

	await t.test("in its own workspace, the same calls find the thing", async () => {
		await endTrial(inBoth.admin, other.place, trial.id);
		const client = await prepared(theirs, other.people.owner, other, adopted.resetEtag);
		const helper = await prepared(
			await AiClient.of(helpers.theirs, other.workspace),
			helpers.theirs,
			other,
			adopted.resetEtag,
		);
		// A draft that is in use is no draft any more, so its version is asked for before its name.
		const same: string[] = [];
		for (const one of named
			.toReversed()
			.toSorted((a, b) => turnOf(a.operation) - turnOf(b.operation))) {
			const { different } = await tellsApart(isForOnePerson(one.operation) ? client : helper, [
				pairIn(theirValues, one),
			]);
			if (different.length === 0) {
				same.push(`${one.operation.name} ${one.input.name}`);
			}
		}
		assert.deepEqual(same.toSorted(), NO_CONTROL);
	});
});
