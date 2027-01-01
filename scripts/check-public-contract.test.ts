import assert from "node:assert/strict";
import { globSync, readFileSync } from "node:fs";
import { mkdir, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";
import { fileURLToPath } from "node:url";

import { parse } from "yaml";

import {
	alertNames,
	catalogSlugs,
	findings,
	metricsIn,
	problemSlugs,
	refusals,
	secretKeys,
} from "./check-public-contract.ts";
import {
	API_OPERATION_REGISTRY,
	apiOperationClassifications,
	apiOperations,
	importedOperationIds,
} from "./lib/api-operation-classification.ts";
import { parseJson } from "./lib/json.ts";
import { WORKFLOW_ENTRY, workflowSources } from "./lib/workflow-author-contract.ts";

const CHART = "deploy/chart/hephaestus/values.schema.json";
const ALERTS = "deploy/chart/hephaestus/files/hephaestus-alerts.yml";
const API_SPEC = "server/openapi.yaml";
const SHIPPED = "server/application/src/test/resources/practices/shipped-definitions.txt";
const CATALOG = "server/application/src/main/resources/practices/catalog.yaml";
const RESULTS = "runtime/src/reviews/workflows/contract/review.ts";
const ENTRY = WORKFLOW_ENTRY;
const PROBLEMS =
	"server/application/src/main/java/de/tum/cit/aet/hephaestus/platform/web/errors/ProblemType.java";
const TEMPLATE = "deploy/chart/hephaestus/templates/server.yaml";

const secretEnv = (env: string, optional = false) =>
	`{{ include "hephaestus.secretEnv" (dict "root" . "env" "${env}"${optional ? ' "optional" true' : ""}) }}\n`;

const chart = (worker: object) =>
	JSON.stringify({
		type: "object",
		properties: { worker: { type: "object", properties: worker } },
	});

const spec = (properties: object, clause: object) =>
	JSON.stringify({
		components: {
			schemas: {
				PracticeDefinition: { type: "object", properties },
				AppliesWhen: { type: "object", properties: clause },
			},
		},
	});

const RELEASE = new Map([
	[
		CHART,
		chart({
			reviews: { type: "integer", minimum: 1, maximum: 64 },
			strategy: { type: "string", enum: ["RollingUpdate", "Recreate"] },
		}),
	],
	[
		ALERTS,
		`groups:
  - name: hephaestus
    rules:
      - alert: QueueStalled
        expr: max(agent_run_oldest_due_age_seconds{job="hephaestus"}) > 3600
`,
	],
	[
		API_SPEC,
		spec(
			{
				criteria: { type: "string" },
				appliesWhen: { $ref: "#/components/schemas/AppliesWhen" },
			},
			{ diffContains: {}, merged: {} },
		),
	],
	[SHIPPED, "clear-comments 0 reviews 0 change digest\n"],
	[
		CATALOG,
		JSON.stringify({ groups: [{ slug: "reviews", practices: [{ slug: "clear-comments" }] }] }),
	],
	[
		RESULTS,
		`export type Severity = "MAJOR";
export type Judgment = { outcome: "MET"; evidence: string } | { outcome: "NOT_MET"; reason: string };
`,
	],
	[
		ENTRY,
		'export function agent() {}\nexport { type Judgment, type Severity } from "./review.ts";\n',
	],
	[PROBLEMS, "public enum ProblemType {\n    STEP_UP_REQUIRED,\n    SYNC_NOT_SUPPORTED;\n}\n"],
	[TEMPLATE, secretEnv("GITHUB_WEBHOOK_SECRET") + secretEnv("GITHUB_CONTRIBUTORS_TOKEN", true)],
]);

const after = (file: string, text: string) => new Map([...RELEASE, [file, text]]);

void test("a release compared with itself loses nothing", () => {
	assert.deepEqual(findings(RELEASE, RELEASE), []);
});

void test("additions are compatible", () => {
	const head = new Map([
		...RELEASE,
		[
			CHART,
			chart({
				reviews: { type: "integer", minimum: 0, maximum: 128 },
				strategy: { type: "string", enum: ["RollingUpdate", "Recreate", "Blue"] },
				turns: { type: "integer" },
			}),
		],
		[
			CATALOG,
			JSON.stringify({
				groups: [{ slug: "reviews", practices: [{ slug: "clear-comments" }, { slug: "new-one" }] }],
			}),
		],
		[ENTRY, `${RELEASE.get(ENTRY) ?? ""}export function added() {}\n`],
		[
			PROBLEMS,
			"public enum ProblemType {\n    STEP_UP_REQUIRED,\n    SYNC_NOT_SUPPORTED,\n    NEW_KIND;\n}\n",
		],
		[TEMPLATE, `${RELEASE.get(TEMPLATE) ?? ""}${secretEnv("SPRING_MAIL_PASSWORD", true)}`],
		["deploy/chart/hephaestus/templates/new.yaml", ""],
	]);
	assert.deepEqual(findings(RELEASE, head), []);
});

for (const [name, head, expected] of [
	[
		"a lost chart value",
		after(CHART, chart({ reviews: { type: "integer", minimum: 1, maximum: 64 } })),
		/Chart value worker\.strategy is gone/u,
	],
	[
		"a lower maximum",
		after(
			CHART,
			chart({
				reviews: { type: "integer", minimum: 1, maximum: 32 },
				strategy: { type: "string", enum: ["RollingUpdate", "Recreate"] },
			}),
		),
		/worker\.reviews: maximum 64 became 32/u,
	],
	[
		"a higher minimum",
		after(
			CHART,
			chart({
				reviews: { type: "integer", minimum: 2, maximum: 64 },
				strategy: { type: "string", enum: ["RollingUpdate", "Recreate"] },
			}),
		),
		/worker\.reviews: minimum 1 became 2/u,
	],
	[
		"a lost enum value",
		after(
			CHART,
			chart({
				reviews: { type: "integer", minimum: 1, maximum: 64 },
				strategy: { type: "string", enum: ["RollingUpdate"] },
			}),
		),
		/worker\.strategy: value "Recreate" is gone/u,
	],
	[
		"a lost type",
		after(
			CHART,
			chart({
				reviews: { type: "string", minimum: 1, maximum: 64 },
				strategy: { type: "string", enum: ["RollingUpdate", "Recreate"] },
			}),
		),
		/worker\.reviews: type integer is gone/u,
	],
	[
		"a new required Secret key",
		after(TEMPLATE, `${RELEASE.get(TEMPLATE) ?? ""}${secretEnv("NEW_WEBHOOK_PASSWORD")}`),
		/requires the Secret key NEW_WEBHOOK_PASSWORD/u,
	],
	[
		"an optional Secret key made required",
		after(TEMPLATE, secretEnv("GITHUB_WEBHOOK_SECRET") + secretEnv("GITHUB_CONTRIBUTORS_TOKEN")),
		/requires the Secret key GITHUB_CONTRIBUTORS_TOKEN/u,
	],
	[
		"a lost problem type",
		after(PROBLEMS, "public enum ProblemType {\n    STEP_UP_REQUIRED;\n}\n"),
		/problem type sync-not-supported is gone/u,
	],
	[
		"a narrowed definition field",
		after(
			API_SPEC,
			spec(
				{
					criteria: { type: "array" },
					appliesWhen: { $ref: "#/components/schemas/AppliesWhen" },
				},
				{ diffContains: {}, merged: {} },
			),
		),
		/practice definition narrowed criteria: type string is gone/u,
	],
	[
		"a lost condition behind a reference",
		after(
			API_SPEC,
			spec(
				{ criteria: { type: "string" }, appliesWhen: { $ref: "#/components/schemas/AppliesWhen" } },
				{ merged: {} },
			),
		),
		/practice definition lost appliesWhen\.diffContains/u,
	],
	[
		"a lost alert",
		after(ALERTS, "groups:\n  - name: hephaestus\n    rules: []\n"),
		/lost alert QueueStalled/u,
	],
	[
		"a renamed metric",
		after(
			ALERTS,
			`groups:\n  - name: hephaestus\n    rules:\n      - alert: QueueStalled\n        expr: max(review_queue_oldest_age_seconds) > 3600\n`,
		),
		/lost metric agent_run_oldest_due_age_seconds/u,
	],
	[
		"a changed item kind for a shipped practice",
		after(SHIPPED, "clear-comments 0 reviews 0 issue digest\n"),
		/clear-comments changed item kind/u,
	],
	[
		"a lost practice slug",
		after(CATALOG, JSON.stringify({ groups: [{ slug: "reviews", practices: [] }] })),
		/catalog lost practice clear-comments/u,
	],
	[
		"a lost group slug",
		after(
			CATALOG,
			JSON.stringify({ groups: [{ slug: "other", practices: [{ slug: "clear-comments" }] }] }),
		),
		/catalog lost group reviews/u,
	],
	[
		"a lost workflow export",
		after(ENTRY, (RELEASE.get(ENTRY) ?? "").replace("export function agent", "function agent")),
		/workflow author API no longer exposes agent/u,
	],
	[
		"a workflow export that is no longer callable",
		after(
			ENTRY,
			(RELEASE.get(ENTRY) ?? "").replace("export function agent() {}", "export const agent = 0;"),
		),
		/workflow author API no longer exposes agent\(\)/u,
	],
	[
		"a new severity",
		after(RESULTS, (RELEASE.get(RESULTS) ?? "").replace('"MAJOR"', '"MAJOR" | "OTHER"')),
		/SEVERITIES changed/u,
	],
	[
		"a new outcome",
		after(
			RESULTS,
			`${(RELEASE.get(RESULTS) ?? "").trim().slice(0, -1)} | { outcome: "PARTLY" };\n`,
		),
		/workflow result’s outcomes changed/u,
	],
] as const) {
	void test(`${name} is refused`, () => {
		assert.match(findings(RELEASE, head).join("\n"), expected);
	});
}

const sized = (size: object) =>
	after(
		CHART,
		chart({
			reviews: { type: "integer", minimum: 1, maximum: 64 },
			strategy: { type: "string", enum: ["RollingUpdate", "Recreate"] },
			size,
		}),
	);

/** A checkout at version 1.0.0 with the given changesets. */
async function checkout(changesets: Record<string, string>): Promise<string> {
	const root = await mkdtemp(path.join(tmpdir(), "public-contract-"));
	await writeFile(path.join(root, "package.json"), JSON.stringify({ version: "1.0.0" }));
	await mkdir(path.join(root, ".changeset"));
	for (const [name, text] of Object.entries(changesets)) {
		await writeFile(path.join(root, ".changeset", `${name}.md`), text);
	}
	return root;
}

void test("a new required Secret key fails unless a major changeset declares the break", async () => {
	// The database roles change: one login became an owner and an application login.
	const head = after(
		TEMPLATE,
		secretEnv("GITHUB_WEBHOOK_SECRET") +
			secretEnv("GITHUB_CONTRIBUTORS_TOKEN", true) +
			secretEnv("DATABASE_OWNER_PASSWORD") +
			secretEnv("DATABASE_APP_PASSWORD"),
	);
	const problems = findings(RELEASE, head);
	assert.deepEqual(problems, [
		"The chart now requires the Secret key DATABASE_APP_PASSWORD",
		"The chart now requires the Secret key DATABASE_OWNER_PASSWORD",
	]);
	const undeclared = await checkout({
		"database-roles": '---\n"hephaestus": minor\n---\n\nThe server connects with its own login.\n',
	});
	const declared = await checkout({
		"database-roles": '---\n"hephaestus": major\n---\n\nThe server connects with its own login.\n',
	});
	try {
		const refused = await refusals(undeclared, "v1.0.0", problems);
		assert.equal(refused.length, 3);
		assert.match(
			refused.join("\n"),
			/DATABASE_OWNER_PASSWORD[\s\S]*breaks what v1\.0\.0 promised/u,
		);
		assert.deepEqual(await refusals(declared, "v1.0.0", problems), []);
	} finally {
		await rm(undeclared, { recursive: true, force: true });
		await rm(declared, { recursive: true, force: true });
	}
});

void test("a changed pattern is refused unless the old one stays as a branch", () => {
	const base = sized({ type: "string", pattern: "^[0-9]+Mi$" });
	assert.deepEqual(findings(base, sized({ type: "string", pattern: "^[0-9]+Gi$" })), [
		"Chart value worker.size: pattern ^[0-9]+Mi$ is gone",
	]);
	const widened = sized({
		anyOf: [
			{ type: "string", pattern: "^[0-9]+Mi$" },
			{ type: "string", pattern: "^[0-9]+Gi$" },
		],
	});
	assert.deepEqual(findings(base, widened), []);
	assert.deepEqual(findings(base, sized({ type: "string" })), []);
});

void test("Secret keys come from secretEnv calls and secretKeyRef blocks", () => {
	assert.deepEqual(
		[
			...secretKeys(`{{ include "hephaestus.secretEnv" (dict "root" . "env" "PGPASSWORD" "key" "DATABASE_ADMIN_PASSWORD") }}
{{ include "hephaestus.secretEnv" (dict "root" . "env" "GITHUB_CONTRIBUTORS_TOKEN" "optional" true) }}
{{ include "hephaestus.secretEnv" (dict "root" . "env" "EXAMPLE_PASSWORD" "optional" true) }}
{{ include "hephaestus.secretEnv" (dict "root" . "env" "EXAMPLE_PASSWORD") }}
- name: PGBACKREST_PG1_USER
  valueFrom:
    secretKeyRef:
      name: {{ .Values.secret.name }}
      key: DATABASE_ADMIN_USERNAME
      optional: true
`),
		],
		[
			["DATABASE_ADMIN_PASSWORD", true],
			["GITHUB_CONTRIBUTORS_TOKEN", false],
			["EXAMPLE_PASSWORD", true],
			["DATABASE_ADMIN_USERNAME", false],
		],
	);
});

void test("problem slugs are the enum constants in their wire form", () => {
	assert.deepEqual(
		[
			...problemSlugs(`public enum ProblemType {
    // A comment, not a constant.
    CSRF_TOKEN_REJECTED,
    STEP_UP_REQUIRED;

    private static final String BASE = "x";
}`),
		],
		["csrf-token-rejected", "step-up-required"],
	);
});

void test("a moved file names the list to update, instead of passing", () => {
	const head = new Map(RELEASE);
	head.delete(PROBLEMS);
	assert.throws(() => findings(RELEASE, head), /Update the file list/u);
});

void test("the metrics of an expression leave out labels, functions, strings and comments", () => {
	assert.deepEqual(
		metricsIn(`# Reads the age of the oldest message, which no other rule reads.
sum by (stream) (increase(webhook_publish_total{job="hephaestus",outcome="failure"}[10m])) > 0
and on (stream) label_replace(up{job="x"}, "a", "b", "c", "d")
unless time() - backup_seconds offset 5m > 2400`),
		["webhook_publish_total", "up", "backup_seconds"],
	);
});

void test("alert names and catalog slugs read each kind", () => {
	assert.deepEqual(
		[...alertNames(RELEASE.get(ALERTS) ?? "")],
		["alert QueueStalled", "metric agent_run_oldest_due_age_seconds"],
	);
	assert.deepEqual(
		[...catalogSlugs(RELEASE.get(CATALOG) ?? "")],
		["group reviews", "practice clear-comments"],
	);
});

const limitedChart = (maximum: number | undefined, listMaximum: number) =>
	JSON.stringify({
		type: "object",
		definitions: { port: { type: "integer", maximum: listMaximum } },
		properties: {
			worker: {
				type: "object",
				properties: {
					turns: {
						oneOf: [
							{ const: "auto" },
							{ type: "integer", ...(maximum !== undefined && { maximum }) },
						],
					},
					ports: { type: "array", items: { $ref: "#/definitions/port" } },
				},
			},
		},
	});

void test("limits behind a reference, a branch and list items count; a wider limit is fine", () => {
	const base = after(CHART, limitedChart(64, 65_535));
	assert.deepEqual(findings(base, after(CHART, limitedChart(64, 65_535))), []);
	assert.deepEqual(findings(base, after(CHART, limitedChart(128, 65_535))), []);
	assert.deepEqual(findings(base, after(CHART, limitedChart(undefined, 65_535))), []);
	assert.deepEqual(findings(base, after(CHART, limitedChart(32, 1024))), [
		"Chart value worker.turns: maximum 64 became 32",
		"Chart value worker.ports[]: maximum 65535 became 1024",
	]);
	const unbounded = after(CHART, limitedChart(undefined, 65_535));
	assert.deepEqual(findings(unbounded, after(CHART, limitedChart(64, 65_535))), [
		"Chart value worker.turns: maximum undefined became 64",
	]);
});

void test("dropping an enum accepts more, so no value is lost", () => {
	const open = chart({
		reviews: { type: "integer", minimum: 1, maximum: 64 },
		strategy: { type: "string" },
	});
	assert.deepEqual(findings(RELEASE, after(CHART, open)), []);
});

function readRepositoryFile(file: string) {
	return readFileSync(new URL(`../${file}`, import.meta.url), "utf8");
}

function normalizeApiResource(resource: string) {
	return resource
		.replace(/^\/api(?=\/)/u, "")
		.replace(/\?.*$/u, "")
		.replace(/[.,;:]$/u, "")
		.replaceAll(/\{[^/]+?\}|<[^/]+?>/gu, "{}");
}

function* curlApiRequests(source: string): Generator<{ method: string; resource: string }> {
	const joinedLines = source.replaceAll(/\\\r?\n[\t ]*/gu, " ");
	for (const [command] of joinedLines.matchAll(/^[\t ]*curl[\t ]+[^\r\n]+/gmu)) {
		const method = /\s(?:--request|-X)\s+(?<method>[A-Z]+)(?=\s|$)/u.exec(command)?.groups?.method;
		const hasData = /\s(?:--data(?:-raw|-binary|-urlencode|-ascii)?|--json|-d)(?=\s|=)/u.test(
			command,
		);
		for (const match of command.matchAll(
			/["']https?:\/\/(?:<[^>\r\n]+>|[^/"'\s]+)(?<resource>\/api\/[^"'\r\n]+)["']/gu,
		)) {
			const resource = match.groups?.resource;
			assert.ok(resource !== undefined);
			yield { method: method ?? (hasData ? "POST" : "GET"), resource };
		}
	}
}

function* documentedApiRequests(source: string): Generator<{ method: string; resource: string }> {
	for (const match of source.matchAll(
		/\b(?<verbs>(?:(?:GET|POST|PUT|PATCH|DELETE|HEAD|OPTIONS|TRACE)(?:\s*(?:,|and|or)\s*)?)+)\s+(?:https?:\/\/(?:<[^>\r\n]+>|[^/\s"'<>]+))?(?<resource>\/(?:<[^>\r\n]+>|\{[^}\r\n]+\}|[^\s"'<>{}])+)/gu,
	)) {
		const { verbs, resource } = match.groups ?? {};
		assert.ok(verbs !== undefined && resource !== undefined);
		for (const method of verbs.match(/GET|POST|PUT|PATCH|DELETE|HEAD|OPTIONS|TRACE/gu) ?? []) {
			yield { method, resource };
		}
	}
	yield* curlApiRequests(source);
}

void test("documented calls accept absolute and relative paths with placeholders", () => {
	assert.deepEqual(
		[
			...documentedApiRequests(
				"GET https://<instance host>/.well-known/oauth-authorization-server\n" +
					"PUT or DELETE /api/workspaces/<workspace slug>/admin/team-work/retention\n" +
					"GET https://hephaestus.example/.well-known/oauth-protected-resource/{resourcePath}\n" +
					"The /api/workspaces/<slug>/admin/team-work/retention path supports changes.",
			),
		],
		[
			{ method: "GET", resource: "/.well-known/oauth-authorization-server" },
			{ method: "PUT", resource: "/api/workspaces/<workspace slug>/admin/team-work/retention" },
			{ method: "DELETE", resource: "/api/workspaces/<workspace slug>/admin/team-work/retention" },
			{ method: "GET", resource: "/.well-known/oauth-protected-resource/{resourcePath}" },
		],
	);
});

void test("the public operation list covers existing documented methods and extension SDK imports", () => {
	const classes = apiOperationClassifications(
		parseJson(readRepositoryFile(API_OPERATION_REGISTRY)),
	);
	const promised = [...classes].filter(([, item]) => item.access === "public").map(([key]) => key);
	assert.notEqual(promised.length, 0);
	const operations = new Map(
		[...apiOperations(parse(readRepositoryFile("server/openapi.yaml")))].map(([key, id]) => [
			id,
			key,
		]),
	);
	for (const operation of promised) {
		assert.ok(
			[...operations.values()].includes(operation),
			`Unknown public operation: ${operation}`,
		);
	}

	const extension = fileURLToPath(new URL("../extension/src/", import.meta.url));
	const imported = new Set<string>();
	for (const file of globSync("**/*.{ts,tsx}", {
		cwd: extension,
		exclude: ["api/**", "**/*.test.*", "testing/**"],
	})) {
		const source = readFileSync(path.join(extension, file), "utf8");
		for (const name of importedOperationIds(file, source)) {
			const operation = operations.get(name);
			assert.ok(
				operation !== undefined && operation !== "",
				`${file} imports unknown SDK operation ${name}`,
			);
			imported.add(operation);
			const classification = classes.get(operation);
			assert.ok(
				classification?.access === "public" && classification.callers.includes("extension"),
				`${file} uses ${operation} without a public classification for the extension`,
			);
		}
	}
	assert.notEqual(imported.size, 0, "extension operations were not inspected");

	const canonical = new Map(
		[...operations.values()].map((operation) => {
			const [method, resource] = operation.split(" ");
			assert.ok(method !== undefined && resource !== undefined);
			assert.notEqual(method, "");
			assert.notEqual(resource, "");
			return [`${method} ${normalizeApiResource(resource)}`, operation];
		}),
	);
	const root = fileURLToPath(new URL("../", import.meta.url));
	const documentedProblems: string[] = [];
	for (const file of globSync("docs/{admin,user}/**/*.{md,mdx}", {
		cwd: root,
		exclude: ["docs/admin/_configuration-reference/**"],
	})) {
		const text = readFileSync(path.join(root, file), "utf8").replaceAll("`", "");
		const checkDocumentedCall = (method: string, resource: string): void => {
			const operation = canonical.get(`${method} ${normalizeApiResource(resource)}`);
			if (operation !== undefined) {
				const classification = classes.get(operation);
				if (
					classification?.access !== "public" ||
					!classification.callers.some((caller) => caller === "operator" || caller === "automation")
				) {
					documentedProblems.push(
						`${file} documents ${operation} without a public operator or automation caller`,
					);
				}
			}
		};
		for (const { method, resource } of documentedApiRequests(text)) {
			checkDocumentedCall(method, resource);
		}
	}
	assert.deepEqual(documentedProblems, []);
});

void test("an export of a workflow implementation file is private unless the entry re-exports it", () => {
	const released = after(
		RESULTS,
		`${RELEASE.get(RESULTS) ?? ""}\nexport function internalPreview() {}\n`,
	);
	assert.deepEqual(findings(released, RELEASE), []);
});

void test("the public contract refuses removal of a workflow function and a field from a re-exported author type", async () => {
	const files = await workflowSources(async (file) => readFile(file, "utf8"));
	const authorTypes = "runtime/src/reviews/workflows/contract/review.ts";
	const entry = files.get(WORKFLOW_ENTRY);
	const types = files.get(authorTypes);
	assert.ok(entry !== undefined && entry.includes("export type Workflow"));
	assert.ok(types !== undefined && types.includes("settledBy: string"));
	const release = new Map([...RELEASE, ...files]);
	const head = new Map([
		...release,
		[WORKFLOW_ENTRY, entry.replace("export type Workflow", "type Workflow")],
		[authorTypes, types.replace("settledBy: string", "")],
	]);
	const lost = findings(release, head);
	assert.ok(lost.includes("The workflow author API no longer exposes Workflow"));
	assert.ok(
		lost.includes(
			"The workflow author API no longer exposes Judgment[COULD_NOT_DETERMINE].settledBy",
		),
	);

	const reads = new Map([
		...release,
		[
			"runtime/src/reviews/workflows/contract/work.ts",
			(files.get("runtime/src/reviews/workflows/contract/work.ts") ?? "").replace(
				"follow: obj({",
				"links: obj({",
			),
		],
	]);
	assert.ok(
		findings(release, reads).includes("The workflow author API no longer exposes Kit.follow"),
	);

	const additions = new Map([
		...release,
		[WORKFLOW_ENTRY, `${entry}\nexport function inspect() {}\n`],
		[
			authorTypes,
			types.replace("settledBy: string", "settledBy: string; readonly sample?: string;"),
		],
	]);
	assert.deepEqual(findings(release, additions), []);
});
