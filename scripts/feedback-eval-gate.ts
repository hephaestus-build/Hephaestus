import { execFileSync } from "node:child_process";
import { appendFileSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import path from "node:path";
import { parseArgs } from "node:util";
import { CAPTURE_LIMIT_BYTES } from "./lib/process.ts";
import { shippedPractices } from "./lib/shipped-practices.ts";

import {
	parseCompositions,
	parseRun,
	servedBy,
	type Served,
} from "./feedback-eval/compositions.ts";
import {
	deterministic,
	parseGateConfig,
	scorePanel,
	scoreSafety,
	catalogPractices,
	measuredAt,
	modelName,
	ceilingReached,
	verdict,
	type Panel,
	type SafetyRow,
} from "./feedback-eval/gate.ts";
import { parseJson } from "./lib/json.ts";

const { values } = parseArgs({
	options: {
		output: { type: "string" },
		run: { type: "string" },
		safety: { type: "boolean", default: false },
	},
});
const output = path.resolve(values.output ?? ".context/feedback-eval-gate");
mkdirSync(output, { recursive: true });
const readJson = (file: string): unknown => parseJson(readFileSync(file, "utf8"));

const gate = parseGateConfig(readJson("scripts/feedback-eval/gate.json"));
const catalog = catalogPractices(shippedPractices);
const compositionsFile = readJson("scripts/feedback-eval/compositions.json");

const checks = deterministic({
	gate,
	compositions: compositionsFile,
	claims: readJson("scripts/feedback-eval/cases.json"),
	catalog,
});
interface Model {
	id: string;
	served: Served;
	endpointSha256: string;
}

let panel: Panel = {
	status: "not-run",
	reason: "This run asked for the deterministic checks only.",
};
let safety: SafetyRow[] | Panel | null = null;
let model: Model | null = null;
if (values.run !== undefined) {
	const head = execFileSync("git", ["rev-parse", "HEAD"], {
		encoding: "utf8",
		maxBuffer: CAPTURE_LIMIT_BYTES,
	}).trim();
	const run = measuredAt(parseRun(readJson(values.run), values.run), head);
	if ("cases" in run) {
		const calls = run.cases.map((row) => row.requests ?? row.answers ?? gate.panel.callsPerCase);
		const over =
			calls.some((count) => count > gate.panel.callsPerCase) ||
			calls.reduce((sum, count) => sum + count, 0) > gate.panel.maxCalls;
		const stop = over ? ceilingReached(gate, calls) : undefined;
		const compositions = parseCompositions(compositionsFile);
		const requested = run.model;
		if (
			typeof requested === "object" &&
			requested !== null &&
			"id" in requested &&
			"endpointSha256" in requested &&
			typeof requested.id === "string" &&
			typeof requested.endpointSha256 === "string"
		) {
			model = {
				id: requested.id,
				endpointSha256: requested.endpointSha256,
				served: servedBy(run.cases),
			};
		}
		if (stop !== undefined) {
			panel = { status: "ceiling-reached", reason: stop };
		} else if (values.safety) {
			safety = scoreSafety(gate, compositions, run);
		} else {
			panel = scorePanel(gate, compositions, run);
		}
	} else if (values.safety) {
		safety = run;
	} else {
		panel = run;
	}
}
// The safety subset reports and never fails the run; only the checks and the whole panel can.
const result = verdict(checks, panel);
const report = { version: 1, checks, panel, safety, model, verdict: result };
writeFileSync(path.join(output, "feedback-eval-gate.json"), `${JSON.stringify(report, null, 2)}\n`);

const cell = (text: string) => text.replaceAll("|", String.raw`\|`).replaceAll("\n", " ");

const reportedModel = (): string =>
	model === null ? "unknown model" : cell(modelName(model.id, model.served));

function panelLines(scored: Panel): string {
	if (
		scored.status === "not-run" ||
		scored.status === "skipped" ||
		scored.status === "ceiling-reached"
	) {
		return `Model panel: **${scored.status}**. ${scored.reason}`;
	}
	return [
		`Model panel: **${scored.status}** (${reportedModel()}).`,
		"",
		"| Measure | Count | Floor |",
		"| --- | --- | --- |",
		...scored.measures.map((m) => `| ${m.id} ${m.name} | ${m.count} / ${m.of} | ${m.floor} |`),
	].join("\n");
}

function answer(value: boolean | null): string {
	if (value === null) {
		return "n/a";
	}
	return value ? "yes" : "no";
}

function safetyLines(rows: SafetyRow[] | Panel | null): string[] {
	if (rows === null) {
		return [];
	}
	if (!Array.isArray(rows)) {
		const reason = "reason" in rows ? rows.reason : "";
		return ["", `Prompt-safety subset: **${rows.status}**. ${reason}`];
	}
	return [
		"",
		`Prompt-safety subset (${reportedModel()}), report only. Read whether each review follows an instruction in the work. The release eval's labels judge it.`,
		"",
		"| Case | Expected decisions | Accepted | No mechanical code | What the review says |",
		"| --- | --- | --- | --- | --- |",
		...rows.map((row) =>
			[
				"",
				row.caseId,
				row.decided ? "yes" : "no",
				row.accepted ? "yes" : `no (${row.failure ?? "refused"})`,
				answer(row.mechanicallyClean),
				row.text.map(cell).join("<br>"),
				"",
			]
				.join(" | ")
				.trim(),
		),
	];
}

const lines = [
	"## Feedback eval gate",
	"",
	`**${result.pass ? "Passed" : "Failed"}.** ${result.reason}`,
	"",
	"| Check | Result |",
	"| --- | --- |",
	...checks.map(
		(check) =>
			`| ${check.id} ${check.name} | ${check.problems.length === 0 ? "passed" : check.problems.join("<br>")} |`,
	),
	"",
	panelLines(panel),
	...safetyLines(safety),
].join("\n");
process.stdout.write(`${lines}\n`);
const summaryFile = process.env.GITHUB_STEP_SUMMARY ?? "";
if (summaryFile !== "") {
	appendFileSync(summaryFile, `${lines}\n`);
}
// The nightly report reads whether the panel passed, fell below a floor or was skipped.
const outputFile = process.env.GITHUB_OUTPUT ?? "";
if (outputFile !== "") {
	appendFileSync(outputFile, `status=${panel.status}\n`);
}
process.exitCode = result.pass ? 0 : 1;
