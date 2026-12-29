import { execFileSync } from "node:child_process";
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import path from "node:path";
import { parseArgs } from "node:util";
import { CAPTURE_LIMIT_BYTES } from "./lib/process.ts";

import { parseCompositions, type RunFile } from "./feedback-eval/compositions.ts";
import { parseGateConfig } from "./feedback-eval/gate.ts";
import { connection, writeSyntheticFeedback } from "./feedback-eval/live.ts";
import privateCases from "./feedback-eval/private-cases.json" with { type: "json" };
import {
	checkPage,
	checkWork,
	pageReader,
	pageReview,
	workReader,
	workReview,
} from "./feedback-eval/workflow-cases.ts";
import { feedbackProof } from "./feedback-eval/workflow-proof.ts";
import { parseJson } from "./lib/json.ts";

const { values } = parseArgs({
	options: {
		output: { type: "string" },
		set: { type: "string", default: "panel" },
		case: { type: "string" },
	},
});
if (values.output === undefined || values.output.length === 0) {
	throw new Error("Give --output for the evaluation files.");
}
if (!["panel", "release", "proof"].includes(values.set)) {
	throw new Error("Use panel, release or proof.");
}
const read = (file: string): unknown => parseJson(readFileSync(file, "utf8"));
const set = parseCompositions(read("scripts/feedback-eval/compositions.json"));
const { panel } = parseGateConfig(read("scripts/feedback-eval/gate.json"));
const release = values.set === "release";
const output = path.resolve(values.output);
mkdirSync(output, { recursive: true });
const save = (name: string, value: unknown) =>
	writeFileSync(path.join(output, name), `${JSON.stringify(value, null, 2)}\n`);
const options = connection(
	panel.reasoningEffort,
	release ? 32_768 : panel.maxOutputTokens,
	panel.callsPerCase,
);
if (values.set === "proof") {
	const proof = await feedbackProof(options, 10);
	save("feedback-proof.json", proof);
	const expected = [
		["WRITTEN"],
		["WRITTEN", "WRITTEN", "WRITTEN"],
		["WRITTEN"],
		["NOTHING_TO_SAY", "NOTHING_TO_SAY"],
		["FAILED"],
		["WRITTEN", "WRITTEN"],
		["FAILED"],
	];
	const offline = proof.cases.find((row) => row.case === "connection-failed");
	if (
		offline?.providerFailed !== true ||
		offline.requests !== 1 ||
		offline.answers !== 0 ||
		proof.cases.length !== expected.length ||
		proof.cases.some(
			(row, index) =>
				row.readers.length !== expected[index]?.length ||
				row.readers.some(
					(reader, person) =>
						reader.status !== expected[index]?.[person] ||
						(row === offline ? reader.model.length > 0 : reader.model.length === 0),
				),
		) ||
		!Object.values(proof.privacy).every(Boolean)
	) {
		process.exitCode = 1;
	}
} else {
	const file = path.join(output, "compositions.json");
	const commit = execFileSync("git", ["rev-parse", "HEAD"], {
		encoding: "utf8",
		maxBuffer: CAPTURE_LIMIT_BYTES,
	}).trim();
	const run: RunFile = {
		version: 1,
		commit,
		model: options.model,
		runner: "feedback-workflow",
		cases: [],
	};
	const recorded = [];
	const byId = new Map(set.cases.map((item) => [item.id, item]));
	const pageIds = privateCases.sourceCases.flatMap((id) =>
		privateCases.supportCounts.map((count) => `${id}/PRACTICE_PAGE/${count}`),
	);
	const defaults = release ? [...byId.keys(), ...pageIds] : panel.cases;
	const ids = values.case === undefined ? defaults : [values.case];
	for (const id of ids) {
		const [source, destination, support] = id.split("/");
		const item = source === undefined ? undefined : byId.get(source);
		if (
			!item ||
			(destination !== undefined &&
				(destination !== "PRACTICE_PAGE" || !["1", "2"].includes(support ?? "")))
		) {
			throw new Error("Choose a published synthetic case.");
		}
		const reader = destination ? pageReader(item, Number(support)) : workReader(item);
		const result = await writeSyntheticFeedback([reader], options, async (_reader, answer) =>
			destination ? checkPage(reader, answer) : checkWork(item, answer),
		);
		recorded.push({ id, ...result });
		const first = result.readers[0];
		const answer = first?.answer ?? null;
		const failure = result.providerFailed ? "PROVIDER" : "WORKFLOW_FAILED";
		const row = {
			id,
			accepted: answer !== null,
			firstAccepted: answer !== null && result.requests === 1,
			answers: result.answers,
			requests: result.requests,
			servedModels: first?.model ?? [],
			failure: answer === null ? failure : null,
			errors: result.refused,
		};
		if (destination) {
			(run.privateCases ??= []).push({
				...row,
				review: answer === null ? null : pageReview(item, answer),
			});
		} else {
			run.cases.push({ ...row, review: answer === null ? null : workReview(item, answer) });
		}
	}
	writeFileSync(file, `${JSON.stringify(run, null, 2)}\n`);
	save("feedback-readers.json", recorded);
}
