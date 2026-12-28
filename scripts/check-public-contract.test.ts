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
	catalogSlugs,
	closedConstant,
	DEEP_LINKS,
	exportedNames,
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

const CHART = "deploy/chart/hephaestus/values.schema.json";
const ALERTS = "deploy/chart/hephaestus/files/hephaestus-alerts.yml";
const API_SPEC = "server/openapi.yaml";
const CATALOG = "server/application/src/main/resources/practices/catalog.yaml";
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
