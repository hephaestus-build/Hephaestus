import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdir, mkdtemp, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { after, test } from "node:test";

import { parse as parseYaml } from "yaml";

import {
	breakLines,
	ACCEPTED_BREAKS,
	compareSpecs,
	comparisonFor,
	headsForMajorRelease,
	installOasdiff,
	latestStableTag,
	readAcceptedBreaks,
	enumChanges,
	nullTypes,
	removedFromContract,
	specOf,
} from "./check-api-compatibility.ts";
import { importedOperationIds } from "./lib/api-operation-classification.ts";
import { environmentForGitFixture } from "./lib/git-environment.ts";
import { asRecord } from "./lib/json.ts";
import { CAPTURE_LIMIT_BYTES } from "./lib/process.ts";

const oasdiff = await installOasdiff();
const directory = await mkdtemp(path.join(tmpdir(), "api-compatibility-test-"));
after(async () => {
	await rm(directory, { recursive: true, force: true });
});

const json = (schema: object) => ({ content: { "application/json": { schema } } });
const item = (properties: Record<string, object> = {}) => ({
	type: "object",
	required: ["id"],
	properties: { id: { type: "string" }, ...properties },
});
const draft = (properties: Record<string, object> = {}) => ({
	type: "object",
	required: ["title"],
	properties: { title: { type: "string" }, ...properties },
});

/** One spec with a list, a create and a delete operation, as the base release publishes it. */
function spec(
	options: {
		optional?: Record<string, object>;
		withDelete?: boolean;
		deleteDeprecated?: boolean;
		responseOnly?: Record<string, object>;
	} = {},
) {
	const { optional = {}, withDelete = true, deleteDeprecated = false, responseOnly = {} } = options;
	return {
		openapi: "3.1.0",
		info: { title: "Fixture", version: "1.0.0" },
		paths: {
			"/items": {
				get: {
					operationId: "listItems",
					responses: {
						"200": {
							description: "Items",
							...json({ type: "array", items: item({ ...optional, ...responseOnly }) }),
						},
					},
				},
				post: {
					operationId: "createItem",
					requestBody: { required: true, ...json(draft(optional)) },
					responses: { "201": { description: "Created", ...json(item(optional)) } },
				},
			},
			...(withDelete && {
				"/items/{id}": {
					delete: {
						operationId: "deleteItem",
						deprecated: deleteDeprecated,
						parameters: [{ name: "id", in: "path", required: true, schema: { type: "string" } }],
						responses: { "204": { description: "Deleted" } },
					},
				},
			}),
		},
	};
}

let fixtures = 0;
async function compare(
	revision: object,
	acceptedBreaks = "",
	baseTag = "v1.2.0",
	majorRelease = false,
	base: object = spec(),
	extensionOnly = false,
) {
	fixtures += 1;
	const name = (role: string) => path.join(directory, `${role}-${fixtures}`);
	await writeFile(name("base"), JSON.stringify(base));
	await writeFile(name("revision"), JSON.stringify(revision));
	await mkdir(name("accepted"));
	for (const [index, line] of acceptedBreaks.split(/\r?\n/u).entries()) {
		await writeFile(path.join(name("accepted"), `${index}.txt`), `${line}\n`);
	}
	return compareSpecs({
		oasdiff,
		base: name("base"),
		baseTag,
		majorRelease,
		extensionOnly,
		revision: name("revision"),
		acceptedBreaks: name("accepted"),
		publicOperations: new Set(["GET /items"]),
		format: "text",
		cwd: directory,
	});
}

const removedDelete = "in API DELETE /items/{id} api path removed without deprecation";

void test("independent accepted-break additions merge and their union accepts both changes", async () => {
	const cwd = await mkdtemp(path.join(directory, "merge-"));
	const accepted = path.join(cwd, ACCEPTED_BREAKS);
	await mkdir(accepted, { recursive: true });
	await writeFile(path.join(accepted, "README.md"), "Entry files are independent.\n");
	const original = spec();
	const base = {
		...original,
		paths: { ...original.paths, "/other": { get: original.paths["/items"].get } },
	};
	await writeFile(path.join(cwd, "base.json"), JSON.stringify(base));
	await writeFile(path.join(cwd, "revision.json"), JSON.stringify(spec({ withDelete: false })));
	const environment = environmentForGitFixture();
	const git = (...args: string[]) =>
		execFileSync("git", args, {
			cwd,
			env: environment,
			encoding: "utf8",
			maxBuffer: CAPTURE_LIMIT_BYTES,
		}).trim();
	git("init", "--quiet", "--initial-branch=main");
	git("config", "user.name", "Fixture");
	git("config", "user.email", "fixture@example.invalid");
	git("add", ".");
	git("commit", "--quiet", "-m", "base");
	git("checkout", "--quiet", "-b", "remove-delete");
	await writeFile(path.join(accepted, "remove-delete.txt"), removedDelete);
	git("add", ACCEPTED_BREAKS);
	git("commit", "--quiet", "-m", "accept delete removal");
	git("checkout", "--quiet", "-b", "remove-other", "main");
	await writeFile(
		path.join(accepted, "remove-other.txt"),
		"in API GET /other api path removed without deprecation",
	);
	git("add", ACCEPTED_BREAKS);
	git("commit", "--quiet", "-m", "accept other removal");
	const options = {
		oasdiff,
		base: "base.json",
		baseTag: "v1.2.0",
		majorRelease: true,
		revision: "revision.json",
		acceptedBreaks: ACCEPTED_BREAKS,
		publicOperations: new Set<string>(),
		format: "text",
		cwd,
	} as const;
	const beforeMerge = await compareSpecs(options);
	assert.equal(beforeMerge.compatible, false);
	git("merge", "--quiet", "--no-edit", "remove-delete");
	assert.equal(git("status", "--porcelain"), "");
	const result = await compareSpecs(options);
	assert.equal(result.compatible, true);
	assert.deepEqual(result.obsolete, []);
	assert.deepEqual(result.problems, []);
});

void test("an empty directory accepts nothing, and a file cannot collect several entries", async () => {
	const accepted = await mkdtemp(path.join(directory, "entries-"));
	await writeFile(path.join(accepted, "README.md"), "See the contributor guide.\n");
	assert.equal(await readAcceptedBreaks(accepted), "");
	await writeFile(
		path.join(accepted, "several.txt"),
		`${removedDelete}\nin API GET /other removed\n`,
	);
	await assert.rejects(readAcceptedBreaks(accepted), /own file/u);
});

void test("duplicate entries form one accepted-break set", async () => {
	const stale = "in API GET /items/{id} api path removed without deprecation";
	const { obsolete } = await compare(spec(), `${stale}\n${stale}\n`);
	assert.deepEqual(obsolete, [stale]);
});

void test("a removed endpoint breaks a client of the base", async () => {
	const { compatible, report } = await compare(spec({ withDelete: false }));
	assert.equal(compatible, false);
	assert.match(report, /api-path-removed-without-deprecation/u);
});

void test("an added optional field in a request and a response is compatible", async () => {
	const { compatible } = await compare(spec({ optional: { note: { type: "string" } } }));
	assert.equal(compatible, true);
});

const withStatus = (values: string[]) =>
	spec({ responseOnly: { status: { type: "string", enum: values } } });

void test("a new value in a response enum is compatible", async () => {
	const { compatible, problems } = await compare(
		withStatus(["OPEN", "CLOSED", "PAUSED"]),
		"",
		"v1.2.0",
		false,
		withStatus(["OPEN", "CLOSED"]),
	);
	assert.equal(compatible, true);
	assert.deepEqual(problems, []);
});

const requestWithStatus = (values: string[]) =>
	spec({ optional: { status: { type: "string", enum: values } } });

void test("a value removed from a request enum still breaks a client", async () => {
	const { compatible } = await compare(
		requestWithStatus(["OPEN"]),
		"",
		"v1.2.0",
		false,
		requestWithStatus(["OPEN", "CLOSED"]),
	);
	assert.equal(compatible, false);
});

const withNote = spec({ responseOnly: { note: { type: "string" } } });

void test("a removed optional response property breaks a client", async () => {
	const { compatible, report } = await compare(spec(), "", "v1.2.0", false, withNote);
	assert.equal(compatible, false);
	assert.match(report, /response-optional-property-removed/u);
});

const deprecatedDelete = spec({ deleteDeprecated: true });

void test("a deprecated operation stays until a major release", async () => {
	const minor = await compare(spec({ withDelete: false }), "", "v1.2.0", false, deprecatedDelete);
	assert.equal(minor.compatible, true, "oasdiff accepts the removal of a deprecated operation");
	assert.match(minor.problems.join("\n"), /in API DELETE \/items\/\{\}/u);
	const major = await compare(spec({ withDelete: false }), "", "v1.2.0", true, deprecatedDelete);
	assert.deepEqual(major.problems, []);
});

const withParameters = (parameters: string) => `paths:
  /items:
    parameters: [{ name: shared, in: query }]
    get:
      parameters: ${parameters}
`;

void test("a removed parameter counts as removed, wherever the spec declares it", () => {
	assert.deepEqual(
		removedFromContract(withParameters("[{ name: page, in: query }]"), withParameters("[]")),
		["in API GET /items parameter query page"],
	);
	assert.deepEqual(
		removedFromContract(withParameters("[]"), withParameters("[{ name: page, in: query }]")),
		[],
	);
});

const withVariable = (variable: string) => `paths:
  /items/{${variable}}:
    get:
      parameters: [{ name: ${variable}, in: path }]
`;

void test("renaming a path variable removes nothing", () => {
	assert.deepEqual(removedFromContract(withVariable("id"), withVariable("itemId")), []);
});

void test("an accepted break passes, and an entry that accepts nothing is obsolete", async () => {
	const stale = "in API GET /items/{id} api path removed without deprecation";
	const { compatible, obsolete, problems } = await compare(
		spec({ withDelete: false }),
		`# Why the endpoint goes.\n${removedDelete}\n${stale}\n`,
		"v1.2.0",
		true,
	);
	assert.equal(compatible, true);
	assert.deepEqual(obsolete, [stale]);
	assert.deepEqual(problems, []);
});

/** A checkout at `version` whose pending changeset, if any, bumps `hephaestus` by `bump`. */
async function checkout(version: string, bump?: "major" | "minor") {
	fixtures += 1;
	const root = path.join(directory, `checkout-${fixtures}`);
	await mkdir(path.join(root, ".changeset"), { recursive: true });
	await writeFile(path.join(root, "package.json"), JSON.stringify({ version }));
	if (bump !== undefined) {
		await writeFile(
			path.join(root, ".changeset", "api-break.md"),
			`---\n"hephaestus": ${bump}\n---\n\nThe delete endpoint is gone.\n`,
		);
	}
	return root;
}

async function compareAfterChangeset(root: string, acceptedBreaks = `${removedDelete}\n`) {
	return compare(
		spec({ withDelete: false }),
		acceptedBreaks,
		"v1.2.0",
		await headsForMajorRelease(root, "v1.2.0"),
	);
}

void test("an accepted break fails the gate outside a major release", async () => {
	const { compatible, problems } = await compareAfterChangeset(await checkout("1.2.0", "minor"));
	assert.equal(compatible, true, "oasdiff accepts the listed break");
	assert.match(problems.join("\n"), /A break needs a major release/u);
});

void test("a pending major changeset lets an accepted break pass", async () => {
	const { compatible, problems } = await compareAfterChangeset(await checkout("1.2.0", "major"));
	assert.equal(compatible, true);
	assert.deepEqual(problems, []);
});

void test("a higher package.json major lets an accepted break pass", async () => {
	const { compatible, problems } = await compareAfterChangeset(await checkout("2.0.0"));
	assert.equal(compatible, true);
	assert.deepEqual(problems, []);
});

void test("a major changeset that pre mode consumed heads for no release after that one", async () => {
	const root = await checkout("1.0.0");
	await mkdir(path.join(root, ".changeset", "pre"), { recursive: true });
	await writeFile(
		path.join(root, ".changeset", "pre", "release-1-0-0.md"),
		'---\n"hephaestus": major\n---\n\nHephaestus 1.0.\n',
	);
	assert.equal(await headsForMajorRelease(root, "v1.0.0"), false);
});

void test("an obsolete entry does not fail the gate", async () => {
	const stale = "in API GET /items/{id} api path removed without deprecation";
	const { compatible, obsolete, problems } = await compare(spec(), `${stale}\n`);
	assert.equal(compatible, true);
	assert.deepEqual(obsolete, [stale]);
	assert.deepEqual(problems, []);
});

void test("a comment that holds a break's line fails the gate", async () => {
	const { compatible, problems } = await compare(
		spec({ withDelete: false }),
		`# Disabled: ${removedDelete}\n`,
	);
	assert.equal(compatible, true, "oasdiff accepts the break through the comment");
	assert.match(problems.join("\n"), /A comment accepts a break/u);
});

void test("the base is the newest stable release tag", () => {
	const listing = [
		"a\trefs/tags/v0.9.9",
		"b\trefs/tags/v0.10.0",
		"c\trefs/tags/v0.11.0-rc.1",
		"d\trefs/tags/v0.10.0-rc.3",
		"e\trefs/tags/release-1",
	].join("\n");
	assert.equal(latestStableTag(listing), "v0.10.0");
	assert.throws(() => latestStableTag("a\trefs/tags/v1.0.0-rc.1\n"), /no stable/u);
});

void test("before 1.0.0, the gate compares the operations of the extension with the newest candidate", () => {
	const zero = ["a\trefs/tags/v0.95.1", "b\trefs/tags/v1.0.0-rc.9", "c\trefs/tags/v1.0.0-rc.31"];
	assert.deepEqual(comparisonFor(zero.join("\n")), { base: "v1.0.0-rc.31", extensionOnly: true });
	const released = [...zero, "d\trefs/tags/v1.0.0", "e\trefs/tags/v1.1.0-rc.1"];
	assert.deepEqual(comparisonFor(released.join("\n")), { base: "v1.0.0", extensionOnly: false });
});

void test("before 1.0.0, only a break of an operation that the extension calls fails", async () => {
	const called = new Set(["listItems"]);
	const optional = { note: { type: "string" } };
	const base = asRecord(parseYaml(specOf(JSON.stringify(spec({ optional })), called)), "base");
	const gate = async (revision: object) => {
		const { compatible, problems } = await compare(revision, "", "v1.0.0-rc.31", true, base, true);
		return { compatible, problems };
	};
	const passed = { compatible: true, problems: [] };
	// The delete is gone, and so are the optional property and the create's response property.
	assert.deepEqual(await gate(spec({ withDelete: false })), passed);
	const withoutList = spec({ optional });
	assert.deepEqual(
		await gate({ ...withoutList, paths: { "/items": { post: withoutList.paths["/items"].post } } }),
		{ compatible: false, problems: [] },
	);

	// A removal needs an entry, also of a parameter and after a deprecation.
	const filtered = spec();
	const note = { name: "note", in: "query", schema: { type: "string" } };
	Object.assign(filtered.paths["/items"].get, { parameters: [note] });
	const filterDeprecated = spec();
	Object.assign(filterDeprecated.paths["/items"].get, {
		parameters: [{ ...note, deprecated: true }],
	});
	const deprecated = spec();
	Object.assign(deprecated.paths["/items"].get, { deprecated: true });
	const { get: _list, ...others } = spec().paths["/items"];
	const { "/items": _items, ...otherPaths } = spec().paths;
	const noted = spec();
	Object.assign(noted.paths["/items"].post, {
		requestBody: { required: true, ...json(draft(optional)) },
	});
	for (const [released, revision, entry, operation = "listItems"] of [
		[filtered, spec(), "in API GET /items deleted the `query` request parameter `note`"],
		[
			filterDeprecated,
			spec(),
			"in API GET /items deleted the `query` request parameter `note` with deprecation",
		],
		[noted, spec(), "in API POST /items removed the request property `note`", "createItem"],
		[
			deprecated,
			{ ...spec(), paths: otherPaths },
			"in API GET /items api path removed with deprecation",
		],
		[
			deprecated,
			{ ...spec(), paths: { "/items": others } },
			"in API GET /items api removed with deprecation",
		],
	] as const) {
		const old = asRecord(parseYaml(specOf(JSON.stringify(released), new Set([operation]))), "base");
		const without = await compare(revision, "", "v1.0.0-rc.31", true, old, true);
		assert.equal(without.compatible, false, entry);
		const accepted = await compare(revision, entry, "v1.0.0-rc.31", true, old, true);
		assert.deepEqual([accepted.compatible, accepted.obsolete], [true, []], accepted.report);
	}
	assert.throws(() => specOf(JSON.stringify(spec()), new Set()), /lacks operations/u);
	assert.throws(() => specOf(JSON.stringify(spec()), new Set(["gone"])), /lacks .*: gone/u);
});

void test("the calls of the extension come from its imports, and a hidden import is refused", () => {
	const named =
		'import {\n\tlistItems,\n\tcreateItem as create,\n\ttype Item,\n} from "~/api/sdk.gen";\n';
	assert.deepEqual(importedOperationIds("api.ts", named), ["listItems", "createItem"]);
	for (const hidden of [
		'import * as sdk from "~/api/sdk.gen";',
		'const sdk = await import("~/api/sdk.gen");',
		'export { listItems } from "~/api/sdk.gen";',
		'import { listItems } from "../api/sdk.gen";',
		'import { listItems } from "~/api/./sdk.gen";',
	]) {
		assert.throws(() => importedOperationIds("api.ts", named + hidden), /by name/u, hidden);
	}
});

void test("oasdiff output that changed shape is refused", () => {
	const change = { text: "t", level: 3, operation: "GET", path: "/a" };
	assert.deepEqual(breakLines(JSON.stringify([change, { ...change, level: 2 }])), [
		"in API GET /a t",
	]);
	for (const malformed of [
		{ ...change, level: 4 },
		{ ...change, path: 1 },
		{ ...change, text: 1 },
	]) {
		assert.throws(() => breakLines(JSON.stringify([malformed])), TypeError);
	}
	assert.throws(() => breakLines("{}"), TypeError);
});

void test("null in a public response is found, inline or through a schema", () => {
	const nullable = spec({ responseOnly: { title: { type: ["string", "null"] } } });
	assert.match(
		nullTypes(nullable, new Set(["GET /items"])).join("\n"),
		/^GET \/items 200.*title$/u,
	);
	const referenced = {
		...spec(),
		components: {
			schemas: {
				Ref: {
					type: "object",
					properties: { at: { anyOf: [{ type: "string" }, { type: "null" }] } },
				},
			},
		},
	};
	referenced.paths["/items"].get.responses["200"] = {
		description: "Items",
		...json({ $ref: "#/components/schemas/Ref" }),
	};
	assert.deepEqual(nullTypes(referenced, new Set(["GET /items"])), ["Ref.properties.at.anyOf[1]"]);
});

void test("null outside the public operations is no problem", () => {
	const nullable = spec({ optional: { title: { type: ["string", "null"] } } });
	assert.deepEqual(nullTypes(nullable, new Set(["DELETE /items/{id}"])), []);
	assert.notDeepEqual(nullTypes(nullable, new Set(["POST /items"])), []);
});

function withPublicStatus(status: object) {
	const fixture = { ...spec(), components: { schemas: { Status: status } } };
	fixture.paths["/items"].get.responses["200"] = {
		description: "Items",
		...json({ type: "object", properties: { status: { $ref: "#/components/schemas/Status" } } }),
	};
	return fixture;
}

void test("a closed public enum gains no value, and an open one neither closes nor drops a known value", () => {
	const items = new Set(["GET /items"]);
	const closed = withPublicStatus({ type: "string", enum: ["MET"] });
	const open = withPublicStatus({ type: "string", examples: ["RUNNING", "DONE"] });
	assert.equal(
		enumChanges(closed, withPublicStatus({ type: "string", examples: ["MET"] }), items).length,
		1,
	);
	assert.deepEqual(
		enumChanges(closed, withPublicStatus({ type: "string", enum: ["MET", "NEW"] }), items).length,
		1,
	);
	assert.deepEqual(
		enumChanges(open, withPublicStatus({ type: "string", enum: ["RUNNING", "DONE"] }), items)
			.length,
		1,
	);
	assert.deepEqual(
		enumChanges(open, withPublicStatus({ type: "string", examples: ["RUNNING"] }), items).length,
		1,
	);
	assert.deepEqual(
		enumChanges(
			open,
			withPublicStatus({ type: "string", examples: ["RUNNING", "DONE", "NEW"] }),
			items,
		),
		[],
	);
	assert.deepEqual(
		enumChanges(closed, withPublicStatus({ type: "string", enum: ["MET", "NEW"] }), new Set()),
		[],
	);
});

void test("a closed public enum that gains a value fails the gate", async () => {
	const result = await compare(
		withPublicStatus({ type: "string", enum: ["MET", "NEW"] }),
		"",
		"v1.0.0",
		false,
		withPublicStatus({ type: "string", enum: ["MET"] }),
	);
	assert.ok(
		result.problems.some((problem) => problem.includes("Status gains NEW")),
		result.problems.join("\n"),
	);
});
