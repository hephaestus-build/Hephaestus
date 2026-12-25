import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { test } from "node:test";

import {
	ALERT_REASON_PAGES,
	caseFiles,
	incompleteAlerts,
	readJavaSources,
	RUNBOOK_URL,
	rulesFor,
	unexplainedAlerts,
	unwatchedSamplers,
} from "./check-alert-rules.ts";

const read = async (path: string) => readFile(new URL(`../${path}`, import.meta.url), "utf8");

const rules = `
groups:
  - name: hephaestus
    rules:
      - record: hephaestus:up
        expr: up
      - alert: HephaestusAnswered
        expr: up == 0
        annotations:
          runbook_url: ${RUNBOOK_URL}
      - alert: HephaestusUntested
        expr: up == 0
        annotations:
          runbook_url: ${RUNBOOK_URL}
`;
const tests = `
tests:
  - alert_rule_test:
      - alertname: HephaestusAnswered
        exp_alerts: []
      - alertname: HephaestusAnswered
        exp_alerts:
          - exp_labels: { severity: warning }
      - alertname: HephaestusUntested
        exp_alerts: []
`;
const runbook = `
## Alert response

| Signal | Contain and diagnose |
| --- | --- |
| Down (\`HephaestusAnswered\`, \`HephaestusUntested\`) | Restart it |

## Later

\`HephaestusElsewhere\`
`;

await test("an alert needs a case that fires it and a case that keeps it silent", () => {
	const onlyFiring = tests.replace(
		"      - alertname: HephaestusAnswered\n        exp_alerts: []\n",
		"",
	);
	assert.deepEqual(incompleteAlerts(rules, onlyFiring, runbook), [
		"HephaestusAnswered: no promtool case in hephaestus-alerts.test.yml keeps it silent",
		"HephaestusUntested: no promtool case in hephaestus-alerts.test.yml fires it",
	]);
});

await test("an alert named only outside the alert response section has no runbook row", () => {
	const elsewhere = rules.replace("HephaestusUntested", "HephaestusElsewhere");
	const firingTests = `${tests}      - alertname: HephaestusElsewhere\n        exp_alerts: []\n      - alertname: HephaestusElsewhere\n        exp_alerts:\n          - exp_labels: {}\n`;
	assert.deepEqual(incompleteAlerts(elsewhere, firingTests, runbook), [
		"HephaestusElsewhere: no row in docs/admin/production-operations-runbook.mdx § Alert response",
	]);
});

await test("a name in a comment, in prose or in a later column is no runbook row", () => {
	const mentioned = `
## Alert response

<!-- \`HephaestusUntested\` -->
Check \`HephaestusUntested\` later.

| Signal | Contain and diagnose |
| --- | --- |
| Down (\`HephaestusAnswered\`) | Compare with \`HephaestusUntested\` |
`;
	const firingTests = `${tests}      - alertname: HephaestusUntested\n        exp_alerts:\n          - exp_labels: {}\n`;
	assert.deepEqual(incompleteAlerts(rules, firingTests, mentioned), [
		"HephaestusUntested: no row in docs/admin/production-operations-runbook.mdx § Alert response",
	]);
});

await test("an alert without the runbook link sends no reader to its row", () => {
	const unlinked = rules.replace(`          runbook_url: ${RUNBOOK_URL}\n`, "");
	const firingTests = `${tests}      - alertname: HephaestusUntested\n        exp_alerts:\n          - exp_labels: {}\n`;
	assert.deepEqual(incompleteAlerts(unlinked, firingTests, runbook), [
		`HephaestusAnswered: no runbook_url annotation ${RUNBOOK_URL}`,
	]);
});

await test("every shipped alert fires in a promtool case and has a runbook row", async () => {
	assert.deepEqual(
		incompleteAlerts(
			await read("deploy/chart/hephaestus/files/hephaestus-alerts.yml"),
			await read("deploy/chart/hephaestus/files/hephaestus-alerts.test.yml"),
			await read("docs/admin/production-operations-runbook.mdx"),
		),
		[],
	);
});

const withCase = (line: string) => () =>
	caseFiles("groups: []", `rule_files: [hephaestus-alerts.yml]\ntests:\n  - ${line}\n`);

void test("every promtool group gets a test file of its own, and the settings and the rule groups stay", async () => {
	const text = await read("deploy/chart/hephaestus/files/hephaestus-alerts.test.yml");
	const files = caseFiles(await read("deploy/chart/hephaestus/files/hephaestus-alerts.yml"), text);
	const written = [...text.matchAll(/^ {2}- name: (?<name>.+)$/gmu)].length;
	assert.ok(written > 0);
	assert.equal([...files.keys()].filter((name) => name.endsWith(".test.json")).length, written);

	const [rulesText, testText] = caseFiles(
		"groups:\n  - {name: a, interval: 5m, rules: [{alert: One, expr: up}]}\n  - {name: b, rules: [{alert: Two, expr: up}]}\n",
		"rule_files: [hephaestus-alerts.yml]\nevaluation_interval: 2m\ngroup_eval_order: [b, a]\ntests:\n  - {name: x, alert_rule_test: [{alertname: Two}]}\n",
	).values();
	assert.deepEqual(JSON.parse(rulesText ?? ""), {
		groups: [
			{ name: "a", interval: "5m", rules: [] },
			{ name: "b", rules: [{ alert: "Two", expr: "up" }] },
		],
	});
	assert.deepEqual(JSON.parse(testText ?? ""), {
		evaluation_interval: "2m",
		group_eval_order: ["b", "a"],
		rule_files: ["0000.rules.json"],
		tests: [{ name: "x", alert_rule_test: [{ alertname: "Two" }] }],
	});
	assert.throws(withCase("interval: 1m"), /needs a name/u);
	// JSON would write both as `null`.
	for (const value of [".inf", ".nan"]) {
		assert.throws(
			withCase(`{name: x, promql_expr_test: [{expr: up, exp_samples: [{value: ${value}}]}]}`),
			/value: (?:Infinity|NaN) cannot go/u,
		);
	}
	assert.throws(
		() => caseFiles("groups: []", "rule_files: [hephaestus-alerts.yml, b.yml]\ntests: []\n"),
		/no other file/u,
	);
});

const chosen = (rule: Record<string, unknown>, group?: Record<string, unknown>) =>
	rulesFor(
		[
			{
				name: "h",
				rules: [
					{ record: "job:raw:rate", expr: "rate(raw_total[5m])" },
					// Prometheus makes a series of the number, in a group without any input.
					{ record: "job:number", expr: "1" },
					{ alert: "Other", expr: "up > 1" },
					{ alert: "Recorded", expr: "job:number == on() (job:number or absent(z))" },
					{ alert: "Asserted", ...rule },
				],
			},
		],
		group ?? { alert_rule_test: [{ alertname: "Asserted" }] },
	)
		.flatMap((each) => each.rules)
		.flat()
		.map((each) => /"(?:record|alert)":"(?<name>[^"]+)"/u.exec(JSON.stringify(each))?.groups?.name);

const feeds = (series: string) => ({ input_series: [{ series, values: "1" }] });

/** The alerts that a group gets, without the rules that each group gets. */
const alerts = (...args: Parameters<typeof chosen>) => {
	const always = ["job:raw:rate", "job:number", "Recorded"];
	const names = chosen(...args).map(String);
	for (const name of always) {
		assert.ok(names.includes(name), name);
	}
	return names.filter((name) => !always.includes(name));
};

void test("a promtool group gets the recording rules, their readers, the alerts it asserts and those that can fail on its series", () => {
	assert.deepEqual(alerts({ expr: "raw_total > 1" }), ["Asserted"]);
	assert.deepEqual(alerts({ expr: "raw_total > 1" }, feeds('up{job="h"}')), ["Other"]);
	assert.deepEqual(alerts({ expr: "a > 1" }, feeds('a{job="h"}')), ["Asserted"]);
	// Two vectors from nothing can collide in a group without any series, one cannot.
	assert.deepEqual(alerts({ expr: "vector(1) == on() (absent(a) or absent(b))" }, {}), [
		"Asserted",
	]);
	assert.deepEqual(alerts({ expr: "a or vector(0)" }, {}), []);
});

void test("a promtool group that asserts an alert which does not exist is refused, also when it expects silence", () => {
	assert.throws(
		() =>
			chosen(
				{ expr: "up" },
				{ name: "stays quiet", alert_rule_test: [{ alertname: "Assertde", exp_alerts: [] }] },
			),
		/"stays quiet" asserts Assertde, which is no alert/u,
	);
});

void test("a promtool group gets every rule when its dependencies cannot be decided", () => {
	for (const rule of [
		{ expr: 'ALERTS{alertname="Other"} == 1' },
		{ expr: 'time() - ALERTS_FOR_STATE{alertname="Other"} > 60' },
		{ expr: '{__name__=~"job:.*"} > 1' },
		{ expr: 'sum({job="h"}) > 1' },
		{ expr: '{job="h"} > 1' },
		{ expr: 'nothing or {job="h"}' },
		{ expr: 'nothing OR{job="h"}' },
		{ expr: 'nothing * on(job) group_left {job="h"}' },
		{ expr: "nothing or # it's here\n{job='h'}" },
		{ expr: "up", annotations: { summary: '{{ with query "job:number" }}{{ end }}' } },
	]) {
		assert.equal(chosen(rule).length, 5, JSON.stringify(rule));
	}
	assert.equal(chosen({ expr: "up" }, { input_series: [{ series: '{job="h"}' }] }).length, 5);
	assert.equal(chosen({ expr: "up" }, { promql_expr_test: [{ expr: "count(ALERTS)" }] }).length, 5);
	assert.deepEqual(alerts({ expr: "up", annotations: { summary: "A slow query" } }), ["Asserted"]);
	assert.deepEqual(alerts({ expr: 'up{uri="/w/{slug}"}' }), ["Asserted"], "a brace in a value");
});

const watching = (expr: string) =>
	`groups:\n  - name: h\n    rules:\n      - alert: HephaestusQueueUnsampled\n        expr: ${expr}\n`;

void test("a sampler failure counter without an alert is refused", () => {
	const sources = [
		'String WATCHED = "queue.sampler.failures";',
		'Counter.builder("runs.sampler.failure").register(meters);',
	];
	assert.deepEqual(
		unwatchedSamplers(watching("increase(queue_sampler_failures_total[15m]) > 10"), sources),
		[
			"runs_sampler_failure_total: no alert in hephaestus-alerts.yml reads this sampler failure counter",
		],
	);
	assert.deepEqual(
		unwatchedSamplers(
			watching(
				"increase(queue_sampler_failures_total[15m]) + increase(runs_sampler_failure_total[15m]) > 10",
			),
			sources,
		),
		[],
	);
});

void test("an alert needs a table row that gives the reason for its threshold", () => {
	assert.deepEqual(
		unexplainedAlerts(rules, ["| `HephaestusAnswered` | `up` | Several failures |"]),
		[`HephaestusUntested: no table row in ${ALERT_REASON_PAGES.join(", ")} gives its threshold`],
	);
	assert.deepEqual(
		unexplainedAlerts(rules, [
			"`HephaestusUntested` in prose",
			"| `HephaestusAnswered`, `HephaestusUntested` | up |",
		]),
		[],
	);
	assert.deepEqual(
		unexplainedAlerts(rules, [
			"| `HephaestusAnswered` | up | Unlike `HephaestusUntested`, it fires |",
		]),
		[`HephaestusUntested: no table row in ${ALERT_REASON_PAGES.join(", ")} gives its threshold`],
	);
});

void test("every shipped alert has a table row that gives its threshold", async () => {
	assert.deepEqual(
		unexplainedAlerts(
			await read("deploy/chart/hephaestus/files/hephaestus-alerts.yml"),
			await Promise.all(ALERT_REASON_PAGES.map(read)),
		),
		[],
	);
});

void test("every sampler failure counter on main has an alert", async () => {
	const sources = await readJavaSources();
	assert.deepEqual(
		unwatchedSamplers(await read("deploy/chart/hephaestus/files/hephaestus-alerts.yml"), sources),
		[],
	);
});
