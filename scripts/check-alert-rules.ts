import { chmod, glob, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { availableParallelism, tmpdir } from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";

import { parse } from "yaml";

import { asArray, asRecord } from "./lib/json.ts";
import { output, run } from "./lib/process.ts";

const rulesFile = "hephaestus-alerts.yml";
const testsFile = "hephaestus-alerts.test.yml";
const runbookFile = "docs/admin/production-operations-runbook.mdx";

/** Where a notification sends its reader: the runbook section whose rows answer each alert. */
export const RUNBOOK_URL =
	"https://docs.hephaestus.build/admin/production-operations-runbook#alert-response";

/**
 * The alerts that are not complete: each alert needs a promtool case in which it fires, one in which
 * it stays silent, a row in the runbook's alert response section, and a `runbook_url` annotation that
 * links that section. promtool itself passes a rule without any test.
 */
export function incompleteAlerts(rules: string, tests: string, runbook: string): string[] {
	const alertRules = asArray(asRecord(parse(rules), rulesFile).groups, "groups")
		.flatMap((group) => asArray(asRecord(group, "group").rules, "rules"))
		.map((rule) => asRecord(rule, "rule"))
		.filter((rule) => typeof rule.alert === "string");
	const alerts = new Set(alertRules.map((rule) => String(rule.alert)));
	const linked = new Set(
		alertRules
			.filter((rule) => asRecord(rule.annotations ?? {}, "annotations").runbook_url === RUNBOOK_URL)
			.map((rule) => String(rule.alert)),
	);
	const cases = asArray(asRecord(parse(tests), testsFile).tests, "tests")
		.flatMap((test) => asArray(asRecord(test, "test").alert_rule_test ?? [], "alert_rule_test"))
		.map((rule) => asRecord(rule, "alert_rule_test"));
	const expecting = (fires: boolean) =>
		new Set(
			cases
				.filter((rule) => asArray(rule.exp_alerts ?? [], "exp_alerts").length > 0 === fires)
				.map((rule) => rule.alertname),
		);
	const [firing, silent] = [expecting(true), expecting(false)];
	const section =
		/^## Alert response$(?<rows>[\s\S]*?)(?=^## |(?![\s\S]))/mu.exec(runbook)?.groups?.rows ?? "";
	// The Signal column of each table row names the alerts that the row answers.
	const answered = new Set(
		section
			.replaceAll(/<!--[\s\S]*?-->/gu, "")
			.split("\n")
			.filter((line) => line.startsWith("|"))
			.flatMap((row) => row.split("|")[1]?.match(/`Hephaestus\w+`/gu) ?? [])
			.map((name) => name.slice(1, -1)),
	);
	return [...alerts].flatMap((alert) => [
		...(firing.has(alert) ? [] : [`${alert}: no promtool case in ${testsFile} fires it`]),
		...(silent.has(alert) ? [] : [`${alert}: no promtool case in ${testsFile} keeps it silent`]),
		...(answered.has(alert) ? [] : [`${alert}: no row in ${runbookFile} § Alert response`]),
		...(linked.has(alert) ? [] : [`${alert}: no runbook_url annotation ${RUNBOOK_URL}`]),
	]);
}

/** The pages whose tables give the reason for each alert's threshold: one row per alert, on one of them. */
export const ALERT_REASON_PAGES = [
	"docs/admin/alert-rules.mdx",
	"docs/admin/observability.mdx",
	"docs/admin/monitoring.mdx",
];

/** The alerts that no first table cell of the reason pages names. A row in the runbook says what to do, not why. */
export function unexplainedAlerts(rules: string, pages: readonly string[]): string[] {
	const named = new Set(
		pages.flatMap((page) =>
			page
				.split("\n")
				.filter((line) => line.startsWith("|"))
				// The first cell names the alerts that the row explains; a later cell can mention any alert.
				.flatMap((row) => row.split("|")[1]?.match(/`Hephaestus\w+`/gu) ?? [])
				.map((name) => name.slice(1, -1)),
		),
	);
	return asArray(asRecord(parse(rules), rulesFile).groups, "groups")
		.flatMap((group) => asArray(asRecord(group, "group").rules, "rules"))
		.map((rule) => asRecord(rule, "rule").alert)
		.filter((alert): alert is string => typeof alert === "string" && !named.has(alert))
		.map(
			(alert) => `${alert}: no table row in ${ALERT_REASON_PAGES.join(", ")} gives its threshold`,
		);
}

/**
 * The counters of samplers that keep their gauges' last values when a pass fails. While a sampler fails, an alert on
 * those gauges reads an old value and stays silent, so each such counter needs an alert of its own.
 */
export function unwatchedSamplers(rules: string, javaSources: readonly string[]): string[] {
	const expressions = asArray(asRecord(parse(rules), rulesFile).groups, "groups")
		.flatMap((group) => asArray(asRecord(group, "group").rules, "rules"))
		.map((rule) => asRecord(rule, "rule"))
		.filter((rule) => typeof rule.alert === "string")
		.map((rule) => String(rule.expr));
	const counters = new Set(
		javaSources.flatMap((source) =>
			[...source.matchAll(/"(?<meter>[a-z0-9_.]+\.sampler\.failures?)"/gu)].map(
				(match) => `${(match.groups?.meter ?? "").replaceAll(".", "_")}_total`,
			),
		),
	);
	return [...counters]
		.filter(
			(counter) =>
				!expressions.some((expression) => new RegExp(`\\b${counter}\\b`, "u").test(expression)),
		)
		.map((counter) => `${counter}: no alert in ${rulesFile} reads this sampler failure counter`);
}

type Fields = Record<string, unknown>;

/** The expression of a rule, and its templates only where one of them asks Prometheus itself. */
function textOf(rule: Fields): string {
	const templates = JSON.stringify([rule.labels ?? {}, rule.annotations ?? {}]);
	return /\{\{[^}]*\bquery\b/u.test(templates) ? "__name__" : String(rule.expr);
}

/** Every word of an expression. A label or a string can keep a rule that the group does not need, never drop one. */
const WORD = /[A-Za-z_:][\w:]*/gu;
const wordsOf = (text: string): ReadonlySet<string> => new Set(text.match(WORD));

// What these read depends on names that the expression does not spell out: the alerts' own series, a metric
// name in a matcher, and a selector without a name. A name stands directly before its brace, and these keywords
// can stand there too.
const UNDECIDABLE =
	/\bALERTS(?:_FOR_STATE)?\b|__name__|(?<![\w:])\{|\b(?:and|atan2|bool|group_left|group_right|or|unless)\{/iu;

// A brace inside a quoted value, such as a route template, opens no selector. A quote in a comment opens no value.
const bare = (text: string) =>
	text.replaceAll(/"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|`[^`]*`|#[^\n]*/gu, '""');

// The functions that make a vector from nothing. In an alert, `time()` and `scalar()` make a number, which
// matches no series.
const FROM_NOTHING =
	/\b(?:absent|absent_over_time|vector|minute|hour|day_of_week|day_of_month|day_of_year|days_in_month|month|year)\s*\(/gu;

/**
 * The rules that can change the verdict of one test group. promtool judges a group by what it asserts, and by the
 * evaluation errors of every rule in the file, such as two series where a match expects one. Thus the group gets:
 *
 * - every recording rule, because no case has to assert one, and two of them can write the same series;
 * - the alerts that it asserts;
 * - each alert that reads a series of the group or a recording rule, which can have one without any input;
 * - each alert that makes two vectors from nothing, because these can collide without any data.
 *
 * Any other alert reads only empty input. One that fails even then fails in the case that asserts it, and every
 * alert has such a case (`incompleteAlerts`). The rule groups and their order stay. If a dependency cannot be
 * decided, the group gets every rule.
 */
export function rulesFor(ruleGroups: readonly Fields[], test: Fields): Fields[] {
	const rulesOf = (group: Fields) =>
		asArray(group.rules, "rules").map((rule) => asRecord(rule, "rule"));
	const all = ruleGroups.flatMap(rulesOf);
	const listed = (key: string) => asArray(test[key] ?? [], key).map((each) => asRecord(each, key));
	const asserted = new Set(listed("alert_rule_test").map((each) => each.alertname));
	for (const name of asserted) {
		// promtool finds no such alert firing, so a case that expects silence would pass and prove nothing.
		if (!all.some((rule) => rule.alert === name)) {
			throw new Error(
				`${testsFile}: "${String(test.name)}" asserts ${String(name)}, which is no alert`,
			);
		}
	}
	const expressions = listed("promql_expr_test").map((each) => String(each.expr));
	const inputs = listed("input_series").map((each) => String(each.series).trim());
	if (
		[...expressions, ...inputs, ...all.map(textOf)].some((text) => UNDECIDABLE.test(bare(text)))
	) {
		return [...ruleGroups];
	}

	const made = (rule: Fields) => [...textOf(rule).matchAll(FROM_NOTHING)].length;
	const present = new Set([
		...inputs.map((series) => /^[\w:]+/u.exec(series)?.[0] ?? ""),
		...all.filter((rule) => typeof rule.record === "string").map((rule) => String(rule.record)),
	]);
	const reaches = (rule: Fields) =>
		typeof rule.record === "string" ||
		asserted.has(rule.alert) ||
		made(rule) > 1 ||
		[...wordsOf(textOf(rule))].some((word) => present.has(word));
	return ruleGroups.map((group) => ({
		...group,
		rules: rulesOf(group).filter(reaches),
	}));
}

/** JSON is YAML, but it has no infinity and no NaN: it would write `null`, which can match another value. */
const asYaml = (value: unknown) =>
	JSON.stringify(value, (key, each: unknown) => {
		if (typeof each === "number" && !Number.isFinite(each)) {
			throw new TypeError(`${key}: ${each} cannot go into a test group's own file`);
		}
		return each;
	});

/** One rules file and one test file for each test group, as text. */
export function caseFiles(rules: string, tests: string): Map<string, string> {
	const parsed = asRecord(parse(rules), rulesFile);
	const ruleGroups = asArray(parsed.groups, "groups").map((group) => asRecord(group, "group"));
	const { tests: groups, ...settings } = asRecord(parse(tests), testsFile);
	if (asArray(settings.rule_files, "rule_files").join(", ") !== rulesFile) {
		throw new Error(`${testsFile}: rule_files names ${rulesFile} and no other file`);
	}
	const files = new Map<string, string>();
	for (const [index, group] of asArray(groups, "tests").entries()) {
		const test = asRecord(group, "test");
		if (typeof test.name !== "string" || test.name === "") {
			throw new Error(`${testsFile}: every test group needs a name`);
		}
		const id = String(index).padStart(4, "0");
		files.set(`${id}.rules.json`, asYaml({ ...parsed, groups: rulesFor(ruleGroups, test) }));
		files.set(
			`${id}.test.json`,
			asYaml({ ...settings, rule_files: [`${id}.rules.json`], tests: [test] }),
		);
	}
	return files;
}

/** Runs promtool, passes its report on, and counts the test files that it judged. */
async function promtoolTest(args: string[]): Promise<number> {
	const report = await output("docker", args).catch((error: unknown) => {
		// `execFile` keeps what the process wrote on the error, and promtool names the failed groups there.
		for (const part of ["stdout", "stderr", "code", "signal"]) {
			console.error(`${part}:`, error instanceof Error ? Reflect.get(error, part) : error);
		}
		throw new Error("promtool: a test group failed", { cause: error });
	});
	return report.match(/^Processing test file: /gmu)?.length ?? 0;
}

const read = async (file: string) => readFile(new URL(`../${file}`, import.meta.url), "utf8");

/** The application's main Java sources, which declare the meter names. */
export async function readJavaSources(): Promise<string[]> {
	const files = await Array.fromAsync(
		glob("server/application/src/main/java/**/*.java", {
			cwd: fileURLToPath(new URL("..", import.meta.url)),
		}),
	);
	return Promise.all(files.map(async (file) => read(file)));
}

if (import.meta.main) {
	const rulesText = await read(`deploy/chart/hephaestus/files/${rulesFile}`);
	const javaSources = await readJavaSources();
	const gaps = [
		...incompleteAlerts(
			rulesText,
			await read(`deploy/chart/hephaestus/files/${testsFile}`),
			await read(runbookFile),
		),
		...unwatchedSamplers(rulesText, javaSources),
		...unexplainedAlerts(rulesText, await Promise.all(ALERT_REASON_PAGES.map(read))),
	];
	if (gaps.length > 0) {
		console.error(gaps.join("\n"));
		process.exit(1);
	}

	// promtool from the Prometheus release image, pinned by its index digest: one pin for CI, Linux and
	// macOS, and no binary to install.
	const prometheusImage =
		"prom/prometheus:v3.17.0-distroless@sha256:da69494562e9fa47571082e3f58f1441f39c5056095f374105ba71480a32245e";
	const promtoolIn = (directory: string) => [
		"run",
		"--rm",
		"--network=none",
		"-v",
		`${directory}:/rules:ro`,
		"--entrypoint",
		"promtool",
		prometheusImage,
	];

	const shipped = fileURLToPath(new URL("../deploy/chart/hephaestus/files", import.meta.url));
	await run("docker", [...promtoolIn(shipped), "check", "rules", `/rules/${rulesFile}`]);
	const cases = caseFiles(rulesText, await read(`deploy/chart/hephaestus/files/${testsFile}`));
	const directory = await mkdtemp(path.join(tmpdir(), "alert-cases-"));
	try {
		await Promise.all(
			[...cases].map(async ([name, text]) => writeFile(path.join(directory, name), text)),
		);
		// The image's user is not the one that wrote the files.
		await chmod(directory, 0o755);
		const names = [...cases.keys()].filter((name) => name.endsWith(".test.json"));
		// promtool uses one core, so each core gets a process and its share of the groups.
		const parts = Math.min(availableParallelism(), names.length);
		// Every process ends first: each one reads the directory, and each one can have failures to report.
		const judged = await Promise.allSettled(
			Array.from({ length: parts }, async (_unused, part) => {
				const mine = names.filter((_name, index) => index % parts === part);
				return promtoolTest([
					...promtoolIn(directory),
					"test",
					"rules",
					...mine.map((name) => `/rules/${name}`),
				]);
			}),
		);
		if (judged.some((each) => each.status === "rejected")) {
			throw new Error("promtool: a test group failed");
		}
		const count = judged.reduce(
			(sum, each) => sum + (each.status === "fulfilled" ? each.value : 0),
			0,
		);
		if (names.length === 0 || count !== names.length) {
			throw new Error(`promtool judged ${count} of the ${names.length} test groups`);
		}
		console.log(`promtool judged ${count} test groups.`);
	} finally {
		await rm(directory, { recursive: true });
	}
}
