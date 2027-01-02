/**
 * The GitHub App guide is the operator's registration template, so what it prescribes has to be what
 * the server actually consumes. A permission it omits is a sync that silently returns nothing, and a
 * subscription it adds ahead of a consumer can crowd older failures out of the redelivery scan.
 */
import assert from "node:assert/strict";
import { glob, readFile } from "node:fs/promises";
import { test } from "node:test";

import { asRecord, asString, asStringArray, parseJson } from "./lib/json.ts";

const PAGE = "docs/admin/github-app-permissions.mdx";
const EVENT_TYPES =
	"server/application/src/main/java/de/tum/cit/aet/hephaestus/context/integrations/github/connections/GitHubEventType.java";

/**
 * GitHub delivers these to every App whether the registration asks for them or not, and offers them
 * in no subscription picker, so the server handles them while the manifest stays silent about them.
 */
const DELIVERED_UNSUBSCRIBED = new Set([
	"installation",
	"installation_repositories",
	"installation_target",
]);

/**
 * GitHub offers these to Apps only, so the fine-grained token table asks for the core contract without
 * them.
 */
const APP_ONLY = new Set(["checks"]);

/** Manifest access levels, keyed by what the page's Level column calls them. */
const LEVELS = new Map([
	["Read", "read"],
	["Read & write", "write"],
]);

const GRAPHQL =
	"server/generated-clients/src/main/resources/graphql/github/{operations,fragments}/*.graphql";
const GITHUB_JAVA = "server/application/src/main/java/**/github/**/*.java";

/**
 * What shows that a feature needs the permission: a field of a GraphQL document, a REST path, or an event that the
 * manifest subscribes to. A mutation writes, and so does a class that names the path and a writing HTTP method. GitHub's schema does not name the permission of a field, so this table does.
 */
const USES = new Map<string, { field: RegExp; path?: RegExp; event?: RegExp }>([
	["metadata", { field: /\brepository\(owner:/u }],
	// The commit sync asks for this field. A review needs the permission too: `GitRepositoryManager` fetches the
	// repository with the token of the App, and a fetch is no API call that this test can see.
	["contents", { field: /\bassociatedPullRequests\b/u }],
	["pull_requests", { field: /\breviewThreads\(/u, path: /"\/pulls"/u }],
	["issues", { field: /\baddComment\(/u, path: /"\/issues"/u }],
	["discussions", { field: /\bdiscussions\(/u }],
	["organization_projects", { field: /\bprojectsV2\(/u }],
	["members", { field: /\bmembersWithRole\b/u }],
	["issue_types", { field: /\bissueTypes\b/u }],
	["checks", { field: /\bcheckRuns\b|\bCheckRun\b/u }],
	["statuses", { field: /\bStatusContext\b/u }],
	[
		"actions",
		{
			field: /\bworkflow(?:Run)?\b/u,
			path: /\/actions\/|\/environments\b/u,
			event: /^workflow_(?:run|job)$/u,
		},
	],
	[
		"deployments",
		{
			field: /\b(?:latestD|d)eployments?\b/u,
			path: /\/deployments\b/u,
			event: /^deploy(?:ment|_key$)/u,
		},
	],
	["merge_queues", { field: /merge_?queue/iu, path: /\/merge-queue\b/u, event: /^merge_/u }],
	[
		"vulnerability_alerts",
		{
			field: /\bvulnerabilityAlerts?\b/u,
			path: /\/dependabot\//u,
			event: /^dependabot_alert$/u,
		},
	],
	[
		"secret_scanning_alerts",
		{
			field: /\bsecretScanning/u,
			path: /\/secret-scanning\//u,
			event: /^secret_scanning_(?:alert|scan)/u,
		},
	],
	[
		"security_events",
		{ field: /\bcodeScanning/u, path: /\/code-scanning\//u, event: /^code_scanning_/u },
	],
]);

/** Held permissions that {@link USES} has no pattern for, so the test cannot see a feature that needs one. */
const WITHOUT_PATTERN = new Set(["administration", "issue_fields", "organization_copilot_metrics"]);

// A string is matched first, so a media type or a URL in it does not start a comment.
const JAVA_STRING_OR_COMMENT =
	/(?<literal>"""[\s\S]*?"""|"(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])*')|\/\*[\s\S]*?\*\/|\/\/.*$/gmu;

/** Each manifest level grants the ones before it. */
const LEVEL_ORDER = ["read", "write", "admin"];

const page = await readFile(PAGE, "utf8");

/** Every `##`…`####` section body, keyed by heading and ending where the next heading starts. */
const SECTIONS = new Map<string, string>();
const headings = [...page.matchAll(/^#{2,4} (?<title>.+)$/gmu)];
for (const [index, heading] of headings.entries()) {
	const title = heading.groups?.title;
	if (title !== undefined) {
		SECTIONS.set(
			title.trim(),
			page.slice(heading.index + heading[0].length, headings[index + 1]?.index),
		);
	}
}

function section(title: string): string {
	const body = SECTIONS.get(title);
	if (body === undefined) {
		throw new Error(`${PAGE} has no "${title}" section`);
	}
	return body;
}

/** A table row's cells, and nothing for prose or for the `| --- |` separator. */
function cells(line: string): string[] {
	const row = line.trim();
	if (!row.startsWith("|") || !row.endsWith("|") || /^[|\s:-]+$/u.test(row)) {
		return [];
	}
	return row
		.slice(1, -1)
		.split("|")
		.map((cell) => cell.trim());
}

/** Manifest key → level, for every `Name (`key`) | Scope | Level | Why` row of a section. */
function grants(title: string): Map<string, string> {
	const granted = new Map<string, string>();
	for (const line of section(title).split("\n")) {
		const cell = cells(line);
		const key = cell.length === 4 ? /\(`(?<key>[a-z_]+)`\)$/u.exec(cell[0] ?? "") : null;
		if (key === null) {
			continue;
		}
		const level = LEVELS.get(cell[2] ?? "");
		assert.ok(level !== undefined, `${title} states an unknown level "${cell[2] ?? ""}"`);
		granted.set(asString(key.groups?.key, "permission key"), level);
	}
	assert.notEqual(granted.size, 0, `${title} lists no permission; the row shape changed`);
	return granted;
}

const block = /```json\n(?<template>[\s\S]*?)```/u.exec(page);
if (block === null) {
	throw new Error(`${PAGE} carries no manifest template`);
}
const manifest = asRecord(
	parseJson(asString(block.groups?.template, "manifest template")),
	`${PAGE} manifest template`,
);
const permissions = asRecord(manifest.default_permissions, "default_permissions");
const events = asStringArray(manifest.default_events, "default_events");

void test("the manifest grants exactly the required permissions", () => {
	assert.deepEqual(
		new Map(Object.entries(permissions).map(([key, level]) => [key, asString(level, key)])),
		grants("Required permissions"),
		"the permission table and the manifest must name the same grants at the same levels",
	);
});

void test("the connection check asks for exactly the required permissions", async () => {
	const check = await readFile(
		"server/application/src/main/java/de/tum/cit/aet/hephaestus/context/integrations/github/connections/connection/GitHubConnectionCheck.java",
		"utf8",
	);
	const required = /REQUIRED = Map\.of\((?<entries>[^)]*)\)/u.exec(check)?.groups?.entries ?? "";
	assert.deepEqual(
		new Map(
			[...required.matchAll(/"(?<key>\w+)",\s*"(?<level>\w+)"/gu)].map((entry) => [
				asString(entry.groups?.key, "permission key"),
				asString(entry.groups?.level, "permission level"),
			]),
		),
		grants("Required permissions"),
		"the permission table and GitHubConnectionCheck must name the same grants at the same levels",
	);
});

async function sources(pattern: string): Promise<string[]> {
	const found: string[] = [];
	for await (const path of glob(pattern)) {
		found.push(await readFile(path, "utf8"));
	}
	assert.notEqual(found.length, 0, `${pattern} matches no file`);
	return found;
}

/** The operations and fragments that a Java class names, and the fragments that those spread. */
function sentDocuments(files: string[], java: string[]): string[] {
	const named = new Map(
		files.map((text) => {
			const name = /^(?:query|mutation|fragment) (?<name>\w+)/mu.exec(text)?.groups?.name;
			return [asString(name, "document name"), text];
		}),
	);
	const sent = new Set(
		[...named.keys()].filter((name) => java.some((text) => text.includes(`"${name}"`))),
	);
	// A set visits what the loop adds, because a fragment can spread another one.
	for (const name of sent) {
		for (const spread of (named.get(name) ?? "").matchAll(/\.{3}(?<name>\w+)/gu)) {
			sent.add(asString(spread.groups?.name, "fragment name"));
		}
	}
	return [...sent].flatMap((name) => named.get(name) ?? []);
}

void test("a feature uses each required permission, and none uses a held one", async () => {
	const required = grants("Required permissions");
	assert.deepEqual(
		new Set([...USES.keys(), ...WITHOUT_PATTERN]),
		new Set([...required.keys(), ...grants("Held permissions").keys()]),
		"each permission of the page names what uses it",
	);
	const classes = await sources(GITHUB_JAVA);
	const java = classes.map((text) => text.replaceAll(JAVA_STRING_OR_COMMENT, "$<literal>"));
	// Some readers hold their GraphQL document in a Java string, which a brace tells from other text.
	const embedded = java
		.map((text) => text.replaceAll(/"\s*\+\s*"/gu, ""))
		.flatMap((text) => text.match(JAVA_STRING_OR_COMMENT) ?? [])
		.filter((literal) => literal.includes("{"));
	const files = await sources(GRAPHQL);
	// A comment can name a field that the document leaves out on purpose.
	const documents = [...embedded, ...sentDocuments(files, java)].map((text) =>
		text.replaceAll(/#.*$/gmu, ""),
	);

	const used = new Map<string, string>();
	for (const [key, { field, path, event }] of USES) {
		const users = documents.filter((text) => field.test(text));
		const calls = java.filter((text) => path?.test(text) === true);
		if (
			users.some((text) => /^[\s"]*mutation\b/mu.test(text)) ||
			calls.some((text) => /\bHttpMethod\.(?:POST|PUT|PATCH|DELETE)\b/u.test(text))
		) {
			used.set(key, "write");
		} else if (
			users.length > 0 ||
			calls.length > 0 ||
			events.some((name) => event?.test(name) === true)
		) {
			used.set(key, "read");
		}
	}

	assert.deepEqual(
		used,
		required,
		"a required permission without a user asks for too much; a held one with a user belongs to the required table",
	);
});

void test("the manifest grants no held permission at its held level", () => {
	const granted = [...grants("Held permissions")].flatMap(([key, held]) => {
		const level = permissions[key];
		return level !== undefined &&
			LEVEL_ORDER.indexOf(asString(level, key)) >= LEVEL_ORDER.indexOf(held)
			? [`${key}: ${asString(level, key)}`]
			: [];
	});

	assert.deepEqual(granted, [], "a held permission is granted by the manifest");
});

void test("the fine-grained token table asks for the core contract GitHub offers to tokens", () => {
	const core = [...grants("Required permissions")].filter(([key]) => !APP_ONLY.has(key));

	assert.deepEqual(
		grants("Fine-grained token permissions"),
		new Map(core),
		"a token without a core permission leaves the sync that reads it empty",
	);
});

void test("the manifest subscribes to exactly the events the server consumes", async () => {
	const source = await readFile(EVENT_TYPES, "utf8");
	const handled = new Set(
		[...source.matchAll(/^\s+[A-Z_\d]+\("(?<value>[a-z_\d]+)"\)/gmu)].flatMap(({ groups }) =>
			groups?.value === undefined ? [] : [groups.value],
		),
	);
	assert.notEqual(handled.size, 0, `${EVENT_TYPES} parsed to no event; the pattern is stale`);

	assert.deepEqual(
		[...events].toSorted(),
		[...handled].filter((event) => !DELIVERED_UNSUBSCRIBED.has(event)).toSorted(),
		"a subscribed event with no handler fills the delivery list, and a handled event with no subscription only ever arrives through scheduled sync",
	);
});

void test("the event table lists exactly the manifest's subscriptions", () => {
	const listed = section("Event subscriptions")
		.split("\n")
		.flatMap((line) => {
			const cell = cells(line);
			const event = cell.length === 2 ? /^`(?<name>[a-z_\d]+)`$/u.exec(cell[0] ?? "") : null;
			return event === null ? [] : [asString(event.groups?.name, "event name")];
		});

	assert.deepEqual(new Set(listed), new Set(events), "the event table and the manifest disagree");
});

void test("no event is both subscribed and deliberately not subscribed", () => {
	const excluded = [...section("Events not subscribed").matchAll(/`(?<name>[a-z_\d]+)`/gu)].flatMap(
		({ groups }) => (groups?.name === undefined ? [] : [groups.name]),
	);
	assert.notEqual(excluded.length, 0, "the exclusion table names no event; the pattern is stale");

	assert.deepEqual(
		excluded.filter((name) => events.includes(name)),
		[],
		"an event cannot be prescribed and excluded on the same page",
	);
});
