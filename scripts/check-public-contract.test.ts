import assert from "node:assert/strict";
import { globSync, readFileSync } from "node:fs";
import { mkdir, mkdtemp, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";
import { fileURLToPath } from "node:url";

import { parse } from "yaml";

import {
	alertNames,
	catalogIdentities,
	catalogSlugs,
	closedConstant,
	DEEP_LINKS,
	exportedNames,
	findings,
	identityBreaks,
	metricsIn,
	problemSlugs,
	refusals,
	secretKeys,
} from "./check-public-contract.ts";
import {
	API_OPERATION_REGISTRY,
	apiOperationClassifications,
	apiOperations,
} from "./lib/api-operation-classification.ts";
import { parseJson } from "./lib/json.ts";

const CHART = "deploy/chart/hephaestus/values.schema.json";
const ALERTS = "deploy/chart/hephaestus/files/hephaestus-alerts.yml";
const CATALOG_SCHEMA =
	"server/application/src/main/resources/practices/default-catalog.schema.json";
const CATALOG = "server/application/src/main/resources/practices/default-catalog.json";
const CONTRACT = "docker/agents/practice-scripts/lib/core/contract.ts";
const ENTRY = "docker/agents/practice-scripts/lib/api.ts";
const SCM = "docker/agents/practice-scripts/kits/scm/api.ts";
const CHAT = "docker/agents/practice-scripts/kits/chat/index.ts";
const DOCS = "docker/agents/practice-scripts/kits/docs/index.ts";
const PROBLEMS =
	"server/application/src/main/java/de/tum/cit/aet/hephaestus/platform/errors/ProblemType.java";
const TEMPLATE = "deploy/chart/hephaestus/templates/server.yaml";

const secretEnv = (env: string, optional = false) =>
	`{{ include "hephaestus.secretEnv" (dict "root" . "env" "${env}"${optional ? ' "optional" true' : ""}) }}\n`;

const chart = (worker: object) =>
	JSON.stringify({
		type: "object",
		properties: { worker: { type: "object", properties: worker } },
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
		CATALOG_SCHEMA,
		JSON.stringify({ type: "object", properties: { $defs: {}, groups: { type: "array" } } }),
	],
	[
		CATALOG,
		JSON.stringify({ groups: [{ slug: "reviews", practices: [{ slug: "clear-comments" }] }] }),
	],
	[
		CONTRACT,
		`export const CONTRACT_VERSION = 3 as const;
export const OUTCOMES = ["MET", "NOT_MET"] as const;
export const SEVERITIES = ["MAJOR"] as const;
`,
	],
	[
		ENTRY,
		"export const definePracticeScript = () => {};\nexport type { Outcome } from './core/practice-script.ts';\n",
	],
	[PROBLEMS, "public enum ProblemType {\n    STEP_UP_REQUIRED,\n    SYNC_NOT_SUPPORTED;\n}\n"],
	[TEMPLATE, secretEnv("GITHUB_WEBHOOK_SECRET") + secretEnv("GITHUB_CONTRIBUTORS_TOKEN", true)],
	[SCM, "export function scm() {}\n"],
	[CHAT, "export function chat() {}\n"],
	[DOCS, "export function docs() {}\n"],
]);

const ROUTES = DEEP_LINKS.map((route) => `'${route}': typeof Route`).join("\n");

const after = (file: string, text: string) => new Map([...RELEASE, [file, text]]);

void test("a release compared with itself loses nothing", () => {
	assert.deepEqual(findings(RELEASE, RELEASE, ROUTES), []);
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
	assert.deepEqual(findings(RELEASE, head, ROUTES), []);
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
			CATALOG_SCHEMA,
			JSON.stringify({ type: "object", properties: { $defs: {}, groups: { type: "object" } } }),
		),
		/definition schema narrowed groups: type array is gone/u,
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
		"a lost definition field",
		after(CATALOG_SCHEMA, JSON.stringify({ type: "object", properties: {} })),
		/definition schema lost groups/u,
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
		"a lost script export",
		after(ENTRY, "export const definePracticeScript = () => {};\n"),
		/lib\/api\.ts no longer exports Outcome/u,
	],
	[
		"a new contract version",
		after(CONTRACT, (RELEASE.get(CONTRACT) ?? "").replace("= 3", "= 4")),
		/CONTRACT_VERSION changed from 3 to 4/u,
	],
	[
		"a fifth outcome",
		after(CONTRACT, (RELEASE.get(CONTRACT) ?? "").replace('"NOT_MET"]', '"NOT_MET", "PARTLY"]')),
		/OUTCOMES changed/u,
	],
] as const) {
	void test(`${name} is refused`, () => {
		assert.match(findings(RELEASE, head, ROUTES).join("\n"), expected);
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
	const problems = findings(RELEASE, head, ROUTES);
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
	assert.deepEqual(findings(base, sized({ type: "string", pattern: "^[0-9]+Gi$" }), ROUTES), [
		"Chart value worker.size: pattern ^[0-9]+Mi$ is gone",
	]);
	const widened = sized({
		anyOf: [
			{ type: "string", pattern: "^[0-9]+Mi$" },
			{ type: "string", pattern: "^[0-9]+Gi$" },
		],
	});
	assert.deepEqual(findings(base, widened, ROUTES), []);
	assert.deepEqual(findings(base, sized({ type: "string" }), ROUTES), []);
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

void test("a deep link without a route is refused", () => {
	const routes = ROUTES.replace("'/settings': typeof Route", "");
	assert.deepEqual(findings(RELEASE, RELEASE, routes), [
		"Posted links lead to /settings, which no route serves",
	]);
});

void test("a moved file names the list to update, instead of passing", () => {
	const head = new Map(RELEASE);
	head.delete(SCM);
	assert.throws(() => findings(RELEASE, head, ROUTES), /Update the file list/u);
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

const VERIFY = { domain: "software-engineering", key: "verify" };

/** A catalog with the identity software-engineering/verify: on a practice of this kind, or retired. */
const identityCatalog = (kind: string, retired = false) =>
	catalogIdentities(
		JSON.stringify(
			retired
				? {
						groups: [{ slug: "reviews", practices: [] }],
						retiredIdentities: [{ kind, identity: VERIFY }],
					}
				: {
						groups: [{ slug: "reviews", practices: [{ slug: "verify", kind, identity: VERIFY }] }],
					},
		),
	);

/** A pull-request practice whose identity holds this key and these former keys. */
const practice = (slug: string, key: string, formerly: string[] = []) => ({
	slug,
	kind: "scm.pull_request",
	identity: { domain: "software-engineering", key, formerly },
});
const twoPractices = (first: object, second: object) =>
	catalogIdentities(JSON.stringify({ groups: [{ slug: "reviews", practices: [first, second] }] }));

void test("a released identity is never lost, never moves kind and never comes back once retired", () => {
	const released = identityCatalog("scm.pull_request");
	const retired = identityCatalog("scm.pull_request", true);
	assert.deepEqual(identityBreaks(released, released), []);
	assert.deepEqual(identityBreaks(released, retired), []);
	assert.deepEqual(identityBreaks(released, identityCatalog("scm.issue")), [
		"The catalog moved the identity software-engineering/verify from scm.pull_request to scm.issue; give the new kind its own key",
	]);
	assert.deepEqual(
		identityBreaks(
			released,
			catalogIdentities(JSON.stringify({ groups: [{ slug: "reviews", practices: [] }] })),
		),
		[
			"The catalog lost the identity software-engineering/verify; retire it in retiredIdentities instead",
		],
	);
	// Retired in one release, then reused for another kind in the next: both steps are refused against the one before.
	assert.deepEqual(identityBreaks(retired, identityCatalog("scm.pull_request")), [
		"The catalog brought back the retired identity software-engineering/verify; give the practice a new key",
	]);
	assert.deepEqual(identityBreaks(retired, identityCatalog("scm.issue", true)), [
		"The catalog moved the identity software-engineering/verify from scm.pull_request to scm.issue; give the new kind its own key",
	]);
	// A renamed key keeps the old one in formerly, so the old key is not lost.
	const renamed = catalogIdentities(
		JSON.stringify({
			groups: [
				{
					slug: "reviews",
					practices: [
						{
							slug: "verify",
							kind: "scm.pull_request",
							identity: {
								domain: "software-engineering",
								key: "check",
								formerly: ["software-engineering/verify"],
							},
						},
					],
				},
			],
		}),
	);
	assert.deepEqual(identityBreaks(released, renamed), []);
	// A former key that moves to another practice of the same kind, or two identities folded into one, are refused.
	const before = twoPractices(
		practice("check", "check", ["software-engineering/verify"]),
		practice("test", "test"),
	);
	assert.deepEqual(
		identityBreaks(
			before,
			twoPractices(
				practice("check", "check"),
				practice("test", "test", ["software-engineering/verify"]),
			),
		),
		[
			"The catalog split the keys of the identity software-engineering/check over software-engineering/check, software-engineering/test; keep them on one practice",
			"The catalog merged the identities software-engineering/check, software-engineering/test into software-engineering/test; each keeps its own practice",
		],
	);
});

/** The identity software-engineering/verify on a pull-request practice, with these classes. */
const withClasses = (classes: string[][]) =>
	catalogIdentities(
		JSON.stringify({
			groups: [
				{
					slug: "reviews",
					practices: [
						{ slug: "verify", kind: "scm.pull_request", identity: { ...VERIFY, classes } },
					],
				},
			],
		}),
	);

void test("a practice that stays keeps its identity, and a rename keeps the released key", () => {
	const before = twoPractices(practice("check", "check"), practice("test", "test"));
	const swapped = twoPractices(practice("check", "test"), practice("test", "check"));
	assert.deepEqual(identityBreaks(before, swapped), [
		"The catalog gave the practice check the identity software-engineering/test instead of software-engineering/check; a practice keeps its identity",
		"The catalog gave the practice test the identity software-engineering/check instead of software-engineering/test; a practice keeps its identity",
	]);
	const renamed = twoPractices(
		practice("check", "verify", ["software-engineering/check"]),
		practice("test", "test"),
	);
	assert.deepEqual(identityBreaks(before, renamed), []);
	// A renamed slug that keeps its key keeps its identity.
	assert.deepEqual(
		identityBreaks(before, twoPractices(practice("checks", "check"), practice("test", "test"))),
		[],
	);
	// A new key without formerly, also when the old key is retired, gets one fix: formerly.
	const fresh = twoPractices(practice("check", "verify"), practice("test", "test"));
	assert.deepEqual(identityBreaks(before, fresh), [
		"The catalog lost the identity software-engineering/check; list it in formerly of the practice check",
	]);
	const retiredInstead = catalogIdentities(
		JSON.stringify({
			groups: [
				{ slug: "reviews", practices: [practice("check", "verify"), practice("test", "test")] },
			],
			retiredIdentities: [
				{ kind: "scm.pull_request", identity: { domain: "software-engineering", key: "check" } },
			],
		}),
	);
	assert.deepEqual(identityBreaks(before, retiredInstead), [
		"The catalog gave the practice check the identity software-engineering/verify instead of software-engineering/check; a practice keeps its identity",
	]);
});

void test("a practice that moves onto a retired key, or to another kind, takes a new key", () => {
	const released = catalogIdentities(
		JSON.stringify({
			groups: [{ slug: "reviews", practices: [practice("check", "check")] }],
			retiredIdentities: [
				{ kind: "scm.pull_request", identity: { domain: "software-engineering", key: "old" } },
			],
		}),
	);
	const moved = catalogIdentities(
		JSON.stringify({ groups: [{ slug: "reviews", practices: [practice("check", "old")] }] }),
	);
	assert.deepEqual(identityBreaks(released, moved), [
		"The catalog lost the identity software-engineering/check; list it in formerly of the practice check",
		"The catalog brought back the retired identity software-engineering/old; give the practice a new key",
	]);
	// A practice on a new kind gets its own key, and the released key retires with the old kind.
	const otherKind = catalogIdentities(
		JSON.stringify({
			groups: [
				{
					slug: "reviews",
					practices: [{ ...practice("check", "check-issue"), kind: "scm.issue" }],
				},
			],
			retiredIdentities: [
				{ kind: "scm.pull_request", identity: { domain: "software-engineering", key: "check" } },
				{ kind: "scm.pull_request", identity: { domain: "software-engineering", key: "old" } },
			],
		}),
	);
	assert.deepEqual(identityBreaks(released, otherKind), []);
});

void test("a released class keeps its first digest first and keeps its digests", () => {
	const a = `v6:${"a".repeat(64)}`;
	const b = `v6:${"b".repeat(64)}`;
	const c = `v6:${"c".repeat(64)}`;
	const released = withClasses([[a, b]]);
	assert.deepEqual(identityBreaks(released, withClasses([[a, b, c]])), []);
	const changed = `The catalog changed the released class ${a} of software-engineering/verify; keep its first digest first and keep its digests`;
	assert.deepEqual(identityBreaks(released, withClasses([[b, a]])), [changed]);
	assert.deepEqual(identityBreaks(released, withClasses([[a]])), [changed]);
});

void test("exports come from declarations and lists, with aliases and types", () => {
	assert.deepEqual(
		[
			...exportedNames(`export const a = 1;
export async function b() {}
export interface C {}
export { d, e as f, type G } from "./x.ts";
export type { H } from "./y.ts";
const hidden = 2;
export default hidden;
`),
		],
		["a", "b", "C", "d", "f", "G", "H", "default"],
	);
});

void test("a whole-module export and a default count as exports", () => {
	assert.deepEqual(
		[...exportedNames('export * from "./a.ts";\nexport const enum E {}\nexport default 1;\n')],
		["E", 'export * from "./a.ts"', "default"],
	);
});

const nestedReads = (reads: object) =>
	JSON.stringify({
		type: "object",
		properties: {
			definition: {
				type: "object",
				$defs: { practiceReads: { type: "object", properties: reads } },
				properties: { reads: { $ref: "#/$defs/practiceReads" } },
			},
		},
	});

void test("a removed field behind a nested definition counts as lost", () => {
	const base = after(CATALOG_SCHEMA, nestedReads({ contract: {}, sources: {} }));
	const head = after(CATALOG_SCHEMA, nestedReads({ contract: {} }));
	assert.deepEqual(findings(base, head, ROUTES), [
		"The practice definition schema lost definition.reads.sources",
	]);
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
	assert.deepEqual(findings(base, after(CHART, limitedChart(64, 65_535)), ROUTES), []);
	assert.deepEqual(findings(base, after(CHART, limitedChart(128, 65_535)), ROUTES), []);
	assert.deepEqual(findings(base, after(CHART, limitedChart(undefined, 65_535)), ROUTES), []);
	assert.deepEqual(findings(base, after(CHART, limitedChart(32, 1024)), ROUTES), [
		"Chart value worker.turns: maximum 64 became 32",
		"Chart value worker.ports[]: maximum 65535 became 1024",
	]);
	const unbounded = after(CHART, limitedChart(undefined, 65_535));
	assert.deepEqual(findings(unbounded, after(CHART, limitedChart(64, 65_535)), ROUTES), [
		"Chart value worker.turns: maximum undefined became 64",
	]);
});

void test("dropping an enum accepts more, so no value is lost", () => {
	const open = chart({
		reviews: { type: "integer", minimum: 1, maximum: 64 },
		strategy: { type: "string" },
	});
	assert.deepEqual(findings(RELEASE, after(CHART, open), ROUTES), []);
});

void test("a closed constant reads across lines and ignores spacing", () => {
	assert.equal(
		closedConstant('export const OUTCOMES = [\n\t"MET",\n\t"NOT_MET",\n] as const;\n', "OUTCOMES"),
		'["MET","NOT_MET",]',
	);
	assert.equal(closedConstant("export const OTHER = 1 as const;\n", "OUTCOMES"), undefined);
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
					"PUT or DELETE /api/workspaces/<workspace slug>/practice-repository\n" +
					"GET https://hephaestus.example/.well-known/oauth-protected-resource/{resourcePath}\n" +
					"The /api/workspaces/<slug>/practice-repository path supports changes.",
			),
		],
		[
			{ method: "GET", resource: "/.well-known/oauth-authorization-server" },
			{ method: "PUT", resource: "/api/workspaces/<workspace slug>/practice-repository" },
			{ method: "DELETE", resource: "/api/workspaces/<workspace slug>/practice-repository" },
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
		for (const match of source.matchAll(
			/import\s*\{(?<names>[^}]+)\}\s*from\s*["']~\/api\/sdk\.gen["']/gu,
		)) {
			const { groups } = match;
			assert.ok(groups !== undefined);
			const { names } = groups;
			assert.ok(names !== undefined && names !== "");
			for (const binding of names.split(",")) {
				const name = binding.trim().split(/\s+as\s+/u)[0];
				if (name === undefined || name === "" || name.startsWith("type ")) {
					continue;
				}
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
