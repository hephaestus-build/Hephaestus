import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { once } from "node:events";
import {
	appendFileSync,
	mkdirSync,
	mkdtempSync,
	readFileSync,
	realpathSync,
	rmSync,
	writeFileSync,
} from "node:fs";
import { createServer, type Server, type ServerResponse } from "node:http";
import { tmpdir } from "node:os";
import path from "node:path";
import { after, before, beforeEach, describe, test } from "node:test";
import { isDeepStrictEqual } from "node:util";

import { ATTEMPT_ENDED } from "../../../main/resources/agent/pi-model-failure.ts";
import { reasonOfReview, stepReasonOf } from "../../../main/resources/agent/pi-workflow.ts";
import type { StepStop } from "../../../main/resources/agent/review-steps.ts";
import { CANDIDATE_LIMITS } from "../../../main/resources/agent/work/practice-scripts/lib/core/contract.ts";
import {
	UnratedError,
	z,
} from "../../../main/resources/agent/work/practice-scripts/lib/core/practice-script.ts";
import {
	capturedLines,
	field,
	runRunner,
	type SessionBehaviour,
	SESSION_CANDIDATE,
	stagePractices,
	type StagedPractice,
} from "./program-host-runner.ts";
import { contextCaptures, recordCapture } from "./record-capture.ts";
import { stageScans, FILE, COMMIT } from "./scan-workspace.ts";

const A = "names-issue";
const B = "says-verify";
const DIGEST = "d".repeat(64);

/** Reads the record once, then checks each practice with it. */
const PROGRAM = `
	const title = await ctx.read("read-record", async (from) => {
		const record = await from.evidence.record("metadata.json");
		return JSON.parse(record.text).title;
	});
	await ctx.each(ctx.assignments, async (assignment) => {
		await ctx.review("check-practice", assignment, {
			context: [{ label: "Title", value: title ?? null }] });
	});`;

const REVIEW_ONLY = `
	await ctx.each(ctx.assignments, async (assignment) => {
		await ctx.review("check-practice", assignment);
	});`;

const sentSchema = z.looseObject({
	path: z.string(),
	kind: z.string(),
	loopKey: z.string().nullable(),
	workflowDigest: z.string(),
	inputDigest: z.string(),
});
interface StoredStep extends z.infer<typeof sentSchema> {
	id: string;
	/** The attempt that began the step last. */
	claim: number;
	status: "RUNNING" | "SUCCEEDED" | "FAILED";
	reason?: unknown;
	output?: unknown;
}

/** The rows of one review job, one for each path, as `ReviewSteps` of the server keeps them over its attempts. */
let steps: StoredStep[] = [];
let claim = 0;
/** The path of each begin of the current attempt. */
let begins: string[] = [];
/** The routes that the gateway drops without an answer. */
let lost: (step: StoredStep) => boolean = () => false;
/** Refusals of the server by the loop key of a step. */
const refusals = new Map<string, StepStop>();
let server: Server;
let url = "";

function answer(response: ServerResponse, status: number, body?: unknown): void {
	response.writeHead(status, { "content-type": "application/json" });
	response.end(body === undefined ? undefined : JSON.stringify(body));
}

before(async () => {
	server = createServer((request, response) => {
		void (async () => {
			let text = "";
			for await (const chunk of request) {
				text += String(chunk);
			}
			const body: unknown = JSON.parse(text);
			if (request.url?.endsWith("/begin") === true) {
				const sent = sentSchema.parse(body);
				const step: StoredStep = { ...sent, id: randomUUID(), claim, status: "RUNNING" };
				begins.push(sent.path);
				if (lost(step)) {
					request.socket.destroy();
					return;
				}
				const code = step.loopKey === null ? undefined : refusals.get(step.loopKey);
				if (code !== undefined) {
					answer(response, code === "STEP_LIMIT" || code === "CALL_UNKNOWN" ? 422 : 409, {
						detail: code === "ATTEMPT_ENDED" ? ATTEMPT_ENDED : code,
					});
					return;
				}
				const place = steps.findIndex((each) => each.path === sent.path);
				const row = steps[place];
				if (
					row?.kind === "AGENT" &&
					row.status === "SUCCEEDED" &&
					row.inputDigest === sent.inputDigest
				) {
					answer(response, 200, { stepId: row.id, done: true, output: row.output });
					return;
				}
				if (row?.claim === claim) {
					if (row.inputDigest === sent.inputDigest) {
						answer(response, 200, { stepId: row.id, done: false });
					} else {
						answer(response, 422, { detail: "STEP_REFUSED" });
					}
					return;
				}
				steps.splice(row === undefined ? steps.length : place, 1, step);
				answer(response, 200, { stepId: step.id, done: false });
				return;
			}
			const step = steps.find((each) => request.url?.endsWith(`/${each.id}/finish`) === true);
			assert.ok(step !== undefined);
			if (step.status === "RUNNING") {
				Object.assign(step, body);
			} else if (
				step.status !== field(body, "status") ||
				step.reason !== field(body, "reason") ||
				!isDeepStrictEqual(step.output, field(body, "output"))
			) {
				// One attempt gives a step one end.
				answer(response, 409, { detail: "STEP_REFUSED" });
				return;
			}
			answer(response, 204);
		})();
	});
	server.listen(0, "127.0.0.1");
	await once(server, "listening");
	const address = server.address();
	assert.ok(address !== null && typeof address === "object");
	url = `http://127.0.0.1:${address.port}/steps`;
});
after(() => server.close());
beforeEach(() => {
	steps = [];
	lost = () => false;
	refusals.clear();
});

interface AttemptOptions {
	program?: string;
	/** The program of the steps `child` and `again`. */
	child?: string;
	scan?: boolean;
	practices?: readonly StagedPractice[];
	/** The runs of the review: the practices that each one checks. */
	runs?: readonly (readonly string[])[];
	sessions?: Record<string, SessionBehaviour>;
	/** The practices whose package lists no model purpose. */
	withoutModel?: readonly string[];
	/** Whether all practices name the same check of the package. */
	sameCheck?: boolean;
	/** Whether the sessions run on the real SDK, against a scripted model. */
	realSdk?: boolean;
	env?: Record<string, string>;
	/** Changes the workspace before the runner starts. */
	change?: (cwd: string) => void;
}

/** One attempt in a new sandbox, against the steps that the earlier ones stored. */
async function attempt(options: AttemptOptions = {}) {
	claim += 1;
	begins = [];
	const cwd =
		options.scan === true
			? stageScans([{ slug: A }, { slug: B }])
			: realpathSync(mkdtempSync(path.join(tmpdir(), "pi-workflow-")));
	const checkOf = (slug: string) => `package-${options.sameCheck === true ? "check" : slug}`;
	try {
		if (options.scan !== true) {
			stagePractices(cwd, options.practices ?? [{ slug: A }, { slug: B }]);
		}
		for (const [place, slugs] of (options.runs ?? [[A, B]]).entries()) {
			const folder = path.join(cwd, "inputs/workflows", String(place));
			mkdirSync(folder, { recursive: true });
			writeFileSync(
				path.join(folder, "run.json"),
				JSON.stringify({
					packageKey: "linked-issue",
					packageDigest: DIGEST,
					identity: `identity-${place}`,
					assignments: slugs.map((slug) => ({
						key: `key-of-${slug}`,
						practice: checkOf(slug),
						slug,
					})),
				}),
			);
			writeFileSync(
				path.join(folder, "workflow.json"),
				JSON.stringify({
					steps: ["child", "again"].map((name) => ({ name, file: "lib/child.ts" })),
					practices: Object.fromEntries(
						slugs.map((slug) => [
							checkOf(slug),
							{
								modelPurposes:
									options.withoutModel?.includes(slug) === true ? [] : ["review-agent"],
							},
						]),
					),
				}),
			);
			writeFileSync(
				path.join(folder, "workflow.ts"),
				`import { defineWorkflow } from "@hephaestus/practice-scripts";
import {scm} from "@hephaestus/practice-scripts/scm";
export default defineWorkflow(async (ctx) => {${options.program ?? PROGRAM}\n});\n`,
			);
			mkdirSync(path.join(folder, "lib"));
			writeFileSync(
				path.join(folder, "lib/child.ts"),
				`import { defineWorkflow } from "@hephaestus/practice-scripts";
export default defineWorkflow(async (ctx) => {${options.child ?? ""}\n});\n`,
			);
		}
		options.change?.(cwd);
		const exit = await runRunner(cwd, options.sessions ?? {}, {
			SANDBOX_STEPS_URL: url,
			...(options.realSdk === true ? { PI_HOST_REAL_SDK: cwd } : {}),
			...options.env,
		});
		const staged = new Map(
			capturedLines(cwd, "staging").flatMap((entry) => {
				const body = field(entry, "body");
				const [result, nonResult] = ["results", "nonResults"].map((name) => {
					const list = field(body, name);
					return Array.isArray(list) ? (list[0] as unknown) : undefined;
				});
				return [[String(field(result ?? nonResult, "practiceSlug")), result ?? nonResult] as const];
			}),
		);
		return {
			cwd,
			exit,
			staged,
			outcomeOf: (slug: string) =>
				field(field(staged.get(slug), "candidate"), "outcome") ?? field(staged.get(slug), "reason"),
			coverageOf: (slug: string) => field(field(staged.get(slug), "candidate"), "coverage"),
			asked: capturedLines(cwd, "model-start").map((line) => field(line, "slug")),
			requests: capturedLines(cwd, "model-requests"),
			admitted: capturedLines(cwd, "admission").length,
			report: readFileSync(path.join(cwd, "out/practice-scripts.json"), "utf8"),
		};
	} finally {
		rmSync(cwd, { recursive: true, force: true });
	}
}

const stepsOf = (kind: string) => steps.filter((step) => step.kind === kind);

void describe("one run of a workflow package", () => {
	void test("keeps a finished answer when the next practice lost two calls", async () => {
		refusals.set(`package-${B}`, "CALL_UNKNOWN");
		const { exit, outcomeOf, asked } = await attempt();
		assert.equal(exit.status, 0, exit.stderr);
		assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["NOT_MET", "CALL_UNKNOWN"]);
		assert.deepEqual(asked, [A]);
	});

	void test("ends the review even when each practice lost two calls", async () => {
		refusals.set(`package-${A}`, "CALL_UNKNOWN").set(`package-${B}`, "CALL_UNKNOWN");
		const { exit, outcomeOf, asked } = await attempt();
		assert.equal(exit.status, 0, exit.stderr);
		assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["CALL_UNKNOWN", "CALL_UNKNOWN"]);
		assert.deepEqual(asked, []);
	});

	void test("reads once, reviews each practice in its own step and stages each answer", async () => {
		const { exit, staged, outcomeOf, coverageOf, asked, admitted } = await attempt();
		assert.equal(exit.status, 0, exit.stderr);
		assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["NOT_MET", "NOT_MET"]);
		assert.deepEqual(asked, [A, B]);
		assert.equal(admitted, 1);

		assert.deepEqual(
			steps.map(({ kind, loopKey, status }) => [kind, loopKey, status]),
			[
				["WORKFLOW", "identity-0", "SUCCEEDED"],
				["READ", null, "SUCCEEDED"],
				["AGENT", `package-${A}`, "SUCCEEDED"],
				["AGENT", `package-${B}`, "SUCCEEDED"],
			],
		);
		const [root, read, a, b] = steps;
		assert.ok(root !== undefined && read !== undefined && a !== undefined && b !== undefined);
		assert.match(root.path, /^linked-issue\[[0-9a-f]{32}\]$/u);
		assert.equal(read.path, `${root.path}/read-record`);
		assert.ok(steps.every((step) => step.workflowDigest === DIGEST));
		assert.deepEqual(root.output, { answered: 2 });
		assert.deepEqual(
			[A, B].map((slug) => field(staged.get(slug), "stepPath")),
			[a.path, b.path],
		);

		// The read step names its source and digest, and none of its text.
		const record = field(read.output, "reads");
		assert.ok(Array.isArray(record));
		assert.equal(field(record[0], "sourcePath"), "evidence/metadata.json");
		assert.match(String(field(record[0], "contentDigest")), /^[0-9a-f]{64}$/u);
		assert.doesNotMatch(JSON.stringify(read.output), /"text"|"quote"/u);

		// The read of the program counts for both practices, beside the one of each session.
		for (const slug of [A, B]) {
			const receipts = field(coverageOf(slug), "receipts");
			assert.ok(Array.isArray(receipts));
			assert.equal(receipts.length, 1);
			assert.equal(field(coverageOf(slug), "reads"), 2);
		}
	});

	void test("leaves the practices without a package on their own path", async () => {
		const { exit, staged, outcomeOf } = await attempt({
			practices: [{ slug: A }, { slug: "alone" }, { slug: B }],
		});
		assert.equal(exit.status, 0, exit.stderr);
		assert.deepEqual([A, B, "alone"].map(outcomeOf), ["NOT_MET", "NOT_MET", "NOT_MET"]);
		assert.equal(stepsOf("AGENT").length, 2);
		assert.equal(field(staged.get("alone"), "stepPath"), undefined);
	});

	void test("does not show the program a practice that a newer review replaced", async () => {
		const { exit, staged } = await attempt({ env: { PI_HOST_REPLACED: A } });
		assert.equal(exit.status, 0, exit.stderr);
		assert.deepEqual([...staged.keys()], [B]);
		assert.deepEqual(
			stepsOf("AGENT").map((step) => step.loopKey),
			[`package-${B}`],
		);
	});

	void test("keeps its code when a session writes to the staged folder", async () => {
		const { exit, outcomeOf } = await attempt({
			runs: [[A], [B]],
			practices: [
				{ slug: A, session: { bash: "echo broken > inputs/workflows/1/workflow.ts" } },
				{ slug: B },
			],
			env: { PI_SESSION_LIMIT: "1" },
		});
		assert.equal(exit.status, 0, exit.stderr);
		assert.equal(outcomeOf(B), "NOT_MET");
		assert.equal(stepsOf("WORKFLOW").length, 2);
	});
});

/** The process of the program ends after the review of B, each time or only beside another open practice. */
const endsInB = (when = "true") => `
	await ctx.each(ctx.assignments, async (assignment) => {
		await ctx.review("check-practice", assignment);
		if (assignment.key === "key-of-${B}" && ${when}) process.exit(1);
	});`;

void describe("a practice of a run", () => {
	void test("without a result leaves the next one alone", async () => {
		const { exit, outcomeOf } = await attempt({ sessions: { [A]: "silent" } });
		assert.equal(exit.status, 0, exit.stderr);
		assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["EXECUTION_FAILED", "NOT_MET"]);
		assert.deepEqual(
			stepsOf("AGENT").map(({ status, reason }) => [status, reason]),
			[
				["FAILED", "INVALID_OUTPUT"],
				["SUCCEEDED", undefined],
			],
		);
	});

	void test("without inputs stays open, and the next attempt reviews it", async () => {
		const first = await attempt({ practices: [{ slug: A }, { slug: B, inputs: false }] });
		assert.equal(first.exit.status, 78, first.exit.stderr);
		assert.deepEqual([...first.staged.keys()], [A]);
		assert.equal(stepsOf("WORKFLOW")[0]?.reason, "PROGRAM_FAILED");
		// The report names the package also for the practice that never started.
		assert.equal(first.report.split(`"digest":"${DIGEST}"`).length, 3);

		const second = await attempt({ practices: [{ slug: B }], runs: [[B]] });
		assert.equal(second.exit.status, 0, second.exit.stderr);
		assert.equal(second.outcomeOf(B), "NOT_MET");
	});

	void test("whose review the host refuses has an invalid output, and no denied read", () => {
		for (const [stop, reason] of [
			["invalid-candidate", "INVALID_OUTPUT"],
			["unread-evidence", "INVALID_OUTPUT"],
			["refused", "READ_DENIED"],
		] as const) {
			assert.equal(stepReasonOf("AGENT", new UnratedError(reasonOfReview(stop))), reason);
		}
	});

	void test("opens no model session when its package names no model purpose", async () => {
		const { exit, outcomeOf, asked } = await attempt({ withoutModel: [A] });
		assert.equal(exit.status, 0, exit.stderr);
		assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["WORKFLOW_FAILED", "NOT_MET"]);
		assert.deepEqual(asked, [B]);
		assert.deepEqual(
			stepsOf("AGENT").map((step) => step.loopKey),
			[`package-${B}`],
		);
	});

	void test("ends without a result when the program checks nothing, beside the result of the other one", async () => {
		const { exit, outcomeOf } = await attempt({
			program: `const [, b] = ctx.assignments; await ctx.review("check-practice", b);`,
		});
		assert.equal(exit.status, 0, exit.stderr);
		assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["WORKFLOW_FAILED", "NOT_MET"]);
		assert.equal(stepsOf("WORKFLOW")[0]?.status, "SUCCEEDED");
	});

	void test("whose program throws ends at once, and a finished one keeps its result", async () => {
		const { exit, outcomeOf, admitted } = await attempt({
			program: `
				await ctx.each(ctx.assignments, async (a) => {
					await ctx.review("check-practice", a);
					if (a === ctx.assignments[1]) throw new Error("broken program");
				});`,
		});
		assert.equal(exit.status, 0, exit.stderr);
		assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["NOT_MET", "WORKFLOW_FAILED"]);
		assert.equal(admitted, 1);
		assert.equal(begins.length, new Set(begins).size, "no step begins again");
	});

	const FAILED_READ = `await ctx.read("read-record", async () => {
		const { UnratedError } = await import("@hephaestus/practice-scripts");
		throw new UnratedError("unavailable", "the file is not captured");
	});`;
	for (const [name, program, outcomes] of [
		[
			"its read failed",
			`await ctx.each(ctx.assignments, async (assignment) => {
				if (assignment === ctx.assignments[0]) { ${FAILED_READ} }
				await ctx.review("check-practice", assignment);
			});`,
			["EVIDENCE_NOT_READ", "NOT_MET"],
		],
		[
			"a shared read failed",
			`const [a, b] = ctx.assignments;
			await ctx.each([a], () => ctx.review("check-practice", a));
			${FAILED_READ}
			await ctx.review("check-practice", b);`,
			["NOT_MET", "EVIDENCE_NOT_READ"],
		],
	] as const) {
		void test(`ends without another attempt when ${name}, and the other result is admitted`, async () => {
			const { exit, outcomeOf, admitted } = await attempt({ program });
			assert.equal(exit.status, 0, exit.stderr);
			assert.deepEqual([outcomeOf(A), outcomeOf(B)], outcomes);
			assert.equal(admitted, 1);
			assert.equal(stepsOf("WORKFLOW")[0]?.status, "SUCCEEDED");
			assert.equal(stepsOf("READ")[0]?.reason, "SOURCE_UNAVAILABLE");
		});
	}

	void test("reviewed twice has the result of the second review", async () => {
		const { exit, outcomeOf, asked, staged } = await attempt({
			program: `
				await ctx.each(ctx.assignments, async (each) => {
					await ctx.review("check-practice", each);
					await ctx.review("check-again", each);
				});`,
		});
		assert.equal(exit.status, 0, exit.stderr);
		assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["NOT_MET", "NOT_MET"]);
		assert.deepEqual(asked, [A, A, B, B]);
		assert.match(String(field(staged.get(A), "stepPath")), /\/check-again\[/u);
	});

	void test("ends after one retry when its program ends twice, and the other result is admitted", async () => {
		const { exit, outcomeOf, asked, admitted } = await attempt({ program: endsInB() });
		assert.equal(exit.status, 0, exit.stderr);
		assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["NOT_MET", "EXECUTION_FAILED"]);
		assert.equal(admitted, 1);
		const [a, b] = stepsOf("AGENT").map((step) => begins.filter((each) => each === step.path));
		assert.deepEqual([a?.length, b?.length], [1, 2]);
		// The retry pays for no finished review again.
		assert.deepEqual(asked, [A, B]);
		assert.equal(stepsOf("WORKFLOW")[0]?.status, "SUCCEEDED");
	});

	void test("has its result when its program ends once", async () => {
		const { exit, outcomeOf, asked, admitted } = await attempt({
			program: endsInB("ctx.assignments.length > 1"),
		});
		assert.equal(exit.status, 0, exit.stderr);
		assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["NOT_MET", "NOT_MET"]);
		assert.deepEqual(asked, [A, B]);
		assert.equal(admitted, 1);
	});

	void test("has its result when its program ends once during a read", async () => {
		const { exit, outcomeOf } = await attempt({
			program: `
				await ctx.each(ctx.assignments, async (assignment) => {
					await ctx.read("read-record", async () => {
						if (assignment.key === "key-of-${B}" && ctx.assignments.length > 1) process.exit(1);
					});
					await ctx.review("check-practice", assignment);
				});`,
		});
		assert.equal(exit.status, 0, exit.stderr);
		assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["NOT_MET", "NOT_MET"]);
		assert.ok(steps.every((step) => step.status === "SUCCEEDED"));
	});

	void test("ends alone when its retry gives a review another input", async () => {
		const { exit, outcomeOf, asked } = await attempt({
			program: `
				await ctx.each(ctx.assignments, async (assignment) => {
					await ctx.review("check-practice", assignment, {
						context: [{ label: "Process", value: String(process.pid) }],
					});
					if (assignment.key === "key-of-${A}") process.exit(1);
				});`,
		});
		assert.equal(exit.status, 0, exit.stderr);
		assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["WORKFLOW_FAILED", "NOT_MET"]);
		assert.deepEqual(asked, [A, B]);
	});
});

/** The sandbox is lost in the review of B. The review of A has ended, and its answer is not staged. */
async function lostInB(program?: string) {
	const { exit, staged, asked } = await attempt({ sessions: { [B]: "crash" }, program });
	assert.equal(exit.status, 2, exit.stderr);
	assert.deepEqual([[...staged.keys()], asked], [[], [A, B]]);
}

const changed = (cwd: string) => {
	appendFileSync(path.join(cwd, "evidence/metadata.json"), "\n");
};

void describe("a later attempt", () => {
	void test("asks no model again for a review that ended, and gives it the same coverage", async () => {
		await lostInB();
		const { exit, asked, staged, coverageOf } = await attempt();
		assert.equal(exit.status, 0, exit.stderr);
		assert.deepEqual(asked, [B]);
		assert.deepEqual([...staged.keys()].toSorted(), [A, B]);
		steps = [];
		const whole = await attempt();
		assert.deepEqual(coverageOf(A), whole.coverageOf(A));
		assert.deepEqual(staged.get(A), whole.staged.get(A));
	});

	void test("never gives a practice the answer to another one with the same check", async () => {
		await attempt({ program: REVIEW_ONLY, practices: [{ slug: A }], runs: [[A]], sameCheck: true });
		const { outcomeOf, asked } = await attempt({
			program: REVIEW_ONLY,
			practices: [{ slug: B }],
			runs: [[B]],
			sameCheck: true,
		});
		assert.equal(outcomeOf(B), "NOT_MET");
		assert.deepEqual(asked, [B]);
	});

	void test("does not use a stored review that could not name each file it read", async () => {
		const first = await attempt({
			program: REVIEW_ONLY,
			practices: [{ slug: A, session: { bash: "rm work/change/diff.patch" } }, { slug: B }],
			sessions: { [B]: "crash" },
		});
		assert.deepEqual([...first.staged.keys()], [], first.exit.stderr);
		assert.equal(field(stepsOf("AGENT")[0]?.output, "complete"), false);
		const { outcomeOf, asked, report } = await attempt({ program: REVIEW_ONLY });
		assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["EXECUTION_FAILED", "NOT_MET"]);
		assert.deepEqual(asked, [B]);
		// The report names the package, and it counts only the reviews that ran.
		const entries = field(JSON.parse(report), "practices");
		assert.ok(Array.isArray(entries));
		assert.deepEqual(
			entries.map((entry) => [field(entry, "program"), field(field(entry, "calls"), "review")]),
			[
				[{ kind: "custom", digest: DIGEST }, 0],
				[{ kind: "custom", digest: DIGEST }, 1],
			],
		);
	});

	void test("uses a stored review that searched a directory", async () => {
		const first = await attempt({
			program: REVIEW_ONLY,
			practices: [{ slug: A, session: { bash: 'rg -n "foo" evidence/src' } }, { slug: B }],
			sessions: { [B]: "crash" },
			change: (cwd) => {
				mkdirSync(path.join(cwd, "evidence/src"));
				writeFileSync(path.join(cwd, "evidence/src/a.ts"), "foo\n");
			},
		});
		assert.deepEqual([...first.staged.keys()], [], first.exit.stderr);
		const { outcomeOf, asked } = await attempt({ program: REVIEW_ONLY });
		assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["NOT_MET", "NOT_MET"]);
		assert.deepEqual(asked, [B]);
	});

	void test("does not use a stored review of a file that is another one now", async () => {
		await lostInB(REVIEW_ONLY);
		const { outcomeOf, asked } = await attempt({ program: REVIEW_ONLY, change: changed });
		assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["EXECUTION_FAILED", "NOT_MET"]);
		assert.deepEqual(asked, [B]);
	});

	void test("asks the model again when the program gives the review another input", async () => {
		await lostInB(REVIEW_ONLY);
		const { outcomeOf, asked } = await attempt({
			program: REVIEW_ONLY.replace("assignment);", `assignment, { directions: ["Look."] });`),
		});
		assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["NOT_MET", "NOT_MET"]);
		assert.deepEqual(asked, [A, B]);
	});

	void test("reads and decides again, and pays for no finished review again", async () => {
		const program = `
			await ctx.each(ctx.assignments, async (a) => {
				await ctx.read("read-record", (from) => from.evidence.record("metadata.json"));
				const review = await ctx.review("check-practice", a);
				await ctx.decide("decide", a, { ...review, summary: "Checked login" });
			});`;
		await lostInB(program);
		const { staged, outcomeOf, asked } = await attempt({
			program: program.replace("Checked login", "Checked password"),
		});
		assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["NOT_MET", "NOT_MET"]);
		assert.deepEqual(asked, [B]);
		assert.equal(field(field(staged.get(A), "candidate"), "summary"), "Checked password");
	});
});

void test("a step that a round names twice refuses only that practice", async () => {
	const { outcomeOf, asked } = await attempt({
		program: `
			await ctx.each(ctx.assignments, async (a) => {
				await ctx.read("read-record", async () => undefined);
				if (a === ctx.assignments[0]) await ctx.read("read-record", async () => undefined);
				await ctx.review("check-practice", a);
			});`,
	});
	assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["WORKFLOW_FAILED", "NOT_MET"]);
	assert.deepEqual(asked, [B]);
});

void test("Standard sends the same model input with packaged neighbors", async () => {
	const practices = [{ slug: A }, { slug: "alone" }, { slug: B }];
	const input = async (runs: string[][]) => {
		const { cwd, exit, outcomeOf, requests } = await attempt({ practices, runs, realSdk: true });
		assert.equal(exit.status, 0, exit.stderr);
		assert.equal(outcomeOf("alone"), "NOT_MET");
		const calls = requests.filter((request) => field(request, "slug") === "alone");
		assert.ok(calls.length > 0);
		// The SDK names the sandbox directory in its system message. Each attempt gets its own.
		return calls.map((call) => {
			const system = field(call, "system");
			assert.ok(typeof system === "string" && typeof call === "object" && call !== null);
			return { ...call, system: system.replace(`<cwd>\n${cwd}\n</cwd>`, "<cwd>") };
		});
	};
	assert.deepEqual(await input([[A, B]]), await input([]));
});

void test("a review by questions gets what the program prepared, and each model call names its step", async () => {
	const answers = [
		{
			answer: "no",
			summary: "The record marks the change as no draft.",
			citations: [{ path: "evidence/metadata.json", startLine: 1, quote: '"is_draft":false' }],
			nextStep: "Mark the change as a draft until it is ready.",
			prerequisite: null,
		},
	];
	const { exit, outcomeOf, requests } = await attempt({
		practices: [
			{
				slug: A,
				questions: [{ key: "names-target", text: "Does the record name a draft change?" }],
				session: { answers },
			},
			{ slug: "alone" },
		],
		runs: [[A]],
		realSdk: true,
	});
	assert.equal(exit.status, 0, exit.stderr);
	assert.equal(outcomeOf(A), "NOT_MET");
	const asked = requests.find((request) => field(request, "slug") === A);
	assert.match(String(field(asked, "turn")), /- Title: `"[^`]+"`/u);
	assert.equal(field(asked, "step"), stepsOf("AGENT")[0]?.id);
	const alone = requests.filter((request) => field(request, "slug") === "alone");
	assert.ok(alone.length > 0);
	assert.ok(alone.every((request) => field(request, "step") === null));
});

/** The SDK sends a failure again whose text names a rate limit. */
const refusedIn = async (
	rule?: string,
	text = "rate limit",
	program = REVIEW_ONLY,
	child?: string,
) =>
	attempt({
		program,
		child,
		practices: [A, B].map((slug) => ({
			slug,
			session: slug === A ? { refusedCalls: { status: 403, rule, text } } : {},
		})),
		realSdk: true,
	});
/** The review of one practice, whose model calls the proxy refuses after `answered` of them. */
const aloneRefused = async (rule: string, { answered = 0, packaged = true } = {}) =>
	attempt({
		program: REVIEW_ONLY,
		practices: [
			{
				slug: A,
				session: {
					calls: Array.from({ length: answered }, () => ({
						tool: "bash",
						args: { command: "ls" },
					})),
					refusedCalls: { status: 403, rule, text: "", after: answered },
				},
			},
		],
		runs: packaged ? [[A]] : [],
		realSdk: true,
	});
const callsOfA = (requests: readonly unknown[]) =>
	requests.filter((request) => field(request, "slug") === A).length;

void describe("a model call that the proxy refuses", () => {
	void test("for the limit of its practice ends that practice for good", async () => {
		const { exit, outcomeOf, requests } = await refusedIn("PRACTICE_BUDGET");
		assert.equal(exit.status, 0, exit.stderr);
		assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["BUDGET", "NOT_MET"]);
		assert.equal(callsOfA(requests), 1);
		assert.equal(stepsOf("AGENT")[0]?.reason, "LIMIT");
	});

	void test("in a shared child ends the child, and the other practice has its result from the retry", async () => {
		const { exit, outcomeOf, admitted } = await refusedIn(
			"PRACTICE_BUDGET",
			"",
			`await ctx.workflow("child", "lib/child.ts");`,
			`for (const assignment of ctx.assignments) {
				await ctx.review("check-practice", assignment);
			}`,
		);
		assert.equal(exit.status, 0, exit.stderr);
		assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["BUDGET", "NOT_MET"]);
		assert.equal(admitted, 1);
		assert.deepEqual(
			stepsOf("WORKFLOW").map((step) => step.status),
			["SUCCEEDED", "SUCCEEDED"],
		);
		assert.equal(stepsOf("AGENT")[0]?.reason, "LIMIT");
	});

	void test("outside ctx.each ends the program, and the other practice has its result from the retry", async () => {
		const { exit, outcomeOf, admitted } = await refusedIn(
			"PRACTICE_BUDGET",
			"",
			`
			for (const assignment of ctx.assignments) {
				await ctx.review("check-practice", assignment);
			}`,
		);
		assert.equal(exit.status, 0, exit.stderr);
		assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["BUDGET", "NOT_MET"]);
		assert.equal(admitted, 1);
	});

	for (const packaged of [true, false]) {
		void test(`for the limit of the only practice ends the review, ${packaged ? "with" : "without"} a package`, async () => {
			const { exit, outcomeOf, admitted } = await aloneRefused("PRACTICE_BUDGET", { packaged });
			assert.equal(exit.status, 0, exit.stderr);
			assert.equal(outcomeOf(A), "BUDGET");
			assert.equal(admitted, 1);
		});
	}

	for (const answered of [0, 1]) {
		void test(`for the step of the only practice twice ends the review after ${answered} answers`, async () => {
			const { exit, outcomeOf, requests } = await aloneRefused("STEP_REFUSED", { answered });
			assert.equal(exit.status, 1, exit.stderr);
			assert.equal(outcomeOf(A), "EXECUTION_FAILED");
			assert.equal(callsOfA(requests), answered + 2);
		});
	}

	for (const [rule, step, reason] of [
		["STEP_REFUSED", "PROGRAM_FAILED", "EXECUTION_FAILED"],
		[undefined, "MODEL_FAILED", "EXECUTION_INCOMPLETE"],
		["ANOTHER_RULE", "MODEL_FAILED", "EXECUTION_INCOMPLETE"],
	] as const) {
		void test(`with ${rule ?? "no rule"} twice ends that practice alone`, async () => {
			const { exit, outcomeOf, requests } = await refusedIn(rule, "refused");
			assert.equal(exit.status, 0, exit.stderr);
			assert.deepEqual([outcomeOf(A), outcomeOf(B)], [reason, "NOT_MET"]);
			assert.equal(callsOfA(requests), 2);
			assert.equal(stepsOf("AGENT")[0]?.reason, step);
			assert.equal(stepsOf("WORKFLOW")[0]?.status, "SUCCEEDED");
			assert.equal(exit.stderr.includes("refusal=ANOTHER_RULE"), rule === "ANOTHER_RULE");
		});
	}

	void test("for its step ends that practice, and one whose provider gave no answer stays open", async () => {
		const { exit, staged, outcomeOf } = await attempt({
			program: REVIEW_ONLY,
			practices: [A, B].map((slug) => ({
				slug,
				session: {
					refusedCalls: {
						status: 403,
						rule: slug === A ? "STEP_REFUSED" : undefined,
						text: "refused",
					},
				},
			})),
			realSdk: true,
		});
		assert.equal(exit.status, 76, exit.stderr);
		assert.deepEqual([...staged.keys()], [A]);
		assert.equal(outcomeOf(A), "EXECUTION_FAILED");
	});

	for (const [name, program, reviews] of [
		["of every practice", REVIEW_ONLY, 2],
		[
			"outside ctx.each, before the program reaches the other practice,",
			`for (const assignment of ctx.assignments) {
				await ctx.review("check-practice", assignment);
			}`,
			1,
		],
	] as const) {
		void test(`${name} is an outage of the provider, so all stay open`, async () => {
			const { exit, staged } = await attempt({
				program,
				practices: [A, B].map((slug) => ({
					slug,
					session: { refusedCalls: { status: 403, text: "refused" } },
				})),
				realSdk: true,
			});
			assert.equal(exit.status, 76, exit.stderr);
			assert.equal(stepsOf("AGENT").length, reviews);
			assert.deepEqual([...staged.keys()], []);
		});
	}
});

void test("the receipts of a stored review stay with the host", async () => {
	await lostInB(REVIEW_ONLY);
	const receipt = {
		sourceKind: "scm.repository.tree",
		sourcePath: "repos/primary/.git/HEAD",
		path: "src/Auth.java",
		version: "a".repeat(40),
		status: "COMPLETE",
		contentDigest: "c".repeat(64),
		startLine: 1,
		endLine: 3,
	};
	const stored = stepsOf("AGENT").find((step) => step.loopKey === `package-${A}`);
	const receipts = field(field(field(stored?.output, "candidate"), "coverage"), "receipts");
	assert.ok(Array.isArray(receipts));
	receipts.push(receipt);

	const { outcomeOf, coverageOf } = await attempt({
		program: `
			await ctx.each(ctx.assignments, async (assignment) => {
				const candidate = await ctx.review("check-practice", assignment);
				if (candidate.coverage.receipts.length > 0) { throw new Error("a receipt"); }
			});`,
	});
	assert.equal(outcomeOf(A), "NOT_MET");
	assert.deepEqual(field(coverageOf(A), "receipts"), [receipt]);
});

for (const code of ["STEP_REFUSED", "STEP_LIMIT"] as const) {
	void test(`${code} on the first review ends the run`, async () => {
		refusals.set(`package-${A}`, code);
		const { outcomeOf, asked } = await attempt();
		assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["WORKFLOW_FAILED", "WORKFLOW_FAILED"]);
		assert.deepEqual(asked, []);
	});
}

void test("an attempt that ended between two reviews keeps the first answer and leaves the other one open", async () => {
	refusals.set(`package-${B}`, "ATTEMPT_ENDED");
	const { exit, staged, outcomeOf, asked, admitted } = await attempt();
	assert.equal(exit.status, 78, exit.stderr);
	assert.equal(outcomeOf(A), "NOT_MET");
	assert.deepEqual([...staged.keys()], [A]);
	assert.deepEqual(asked, [A]);
	assert.equal(admitted, 0);
});

void test("a gateway that is lost between two reviews keeps the first answer and ends retryable", async () => {
	lost = (step) => step.loopKey === `package-${B}`;
	const { exit, staged, asked } = await attempt();
	assert.equal(exit.status, 75, exit.stderr);
	assert.deepEqual([...staged.keys()], [A]);
	assert.deepEqual(asked, [A]);
});

void describe("a code decision over JSON records", () => {
	const capture = recordCapture("record");

	function stageRecords(cwd: string, fixture: typeof capture) {
		for (const [file, text] of Object.entries(fixture.contents)) {
			mkdirSync(path.dirname(path.join(cwd, file)), { recursive: true });
			writeFileSync(path.join(cwd, file), text);
		}
		writeFileSync(path.join(cwd, "evidence/manifest.json"), JSON.stringify(fixture.manifest));
	}

	const source = "scm.pull-request.core";
	const title = capture.texts.find((text) => text.path === "evidence/metadata.json#/title");
	assert.ok(title);
	const titleCitation = {
		sourceKind: source,
		sourcePath: title.stagedPath,
		path: title.path,
		startLine: 1,
		endLine: 1,
		quote: capture.contents[title.stagedPath],
	};

	async function decide(
		reads: string[],
		citation?: typeof titleCitation,
		readsSources = [source],
		fixture = capture,
	) {
		return attempt({
			practices: [{ slug: A, readsSources, itemKind: fixture.manifest.itemKind }],
			runs: [[A]],
			withoutModel: [A],
			change: (cwd) => stageRecords(cwd, fixture),
			program: `
				const [a] = ctx.assignments;
				const citation = await ctx.read("read-record", async (from) => {
					for (const file of ${JSON.stringify(reads)}) await from.evidence.record(file);
					return ${citation === undefined ? 'from.evidence.citeRecord("metadata.json", 1)' : JSON.stringify(citation)};
				});
				await ctx.decide("decide", a, {
					outcome: "MET", summary: "Record found", explanation: "The record has a title.",
					citations: [citation], evidence: {},
				});`,
		});
	}

	for (const { name, capture: fixture, record, string, other } of contextCaptures) {
		const citation = {
			...titleCitation,
			sourceKind: string.source,
			sourcePath: string.stagedPath,
			path: string.path,
			quote: fixture.contents[string.stagedPath],
		};
		const reads = (file: string) =>
			[...other, file].map((target) => path.relative("inputs/context", target));
		void test(`${name} accepts Met after the record read without its extracted copy`, async () => {
			const result = await decide(reads(record.stagedPath), citation, [string.source], fixture);
			assert.equal(result.outcomeOf(A), "MET", result.exit.stderr);
		});
		void test(`${name} refuses Met after only the extracted copy was read`, async () => {
			const result = await decide(reads(string.stagedPath), citation, [], fixture);
			assert.equal(result.outcomeOf(A), "EVIDENCE_NOT_READ");
			assert.match(String(field(stepsOf("CODE")[0], "error")), /met_coverage_incomplete/u);
		});
	}

	const document = contextCaptures.find(({ name }) => name === "document");
	assert.ok(document);
	const recordCitation = {
		...titleCitation,
		sourceKind: document.record.source,
		path: document.record.path,
		sourcePath: "inputs/context/document.md",
		quote: document.capture.contents[document.record.stagedPath],
	};

	void test("another read file cannot witness an unread record", async () => {
		const result = await decide(["document.md"], recordCitation, [], document.capture);
		assert.equal(result.outcomeOf(A), "EVIDENCE_NOT_READ");
		assert.match(String(field(stepsOf("CODE")[0], "error")), /met_coverage_incomplete/u);
	});

	void test("reading the cited record still requires a separate witness to be read", async () => {
		const result = await decide(["document.json"], recordCitation, [], document.capture);
		assert.equal(result.outcomeOf(A), "EVIDENCE_NOT_READ");
		assert.match(String(field(stepsOf("CODE")[0], "error")), /met_coverage_incomplete/u);
	});

	void test("accepts Met after a complete read of both records", async () => {
		const result = await decide(["metadata.json", "metadata-alias.json"]);
		assert.equal(result.outcomeOf(A), "MET", result.exit.stderr);
		assert.deepEqual(result.asked, []);
	});

	void test("a complete read covers a citation of the record's extracted title", async () => {
		const result = await decide(["metadata.json", "metadata-alias.json"], titleCitation);
		assert.equal(result.outcomeOf(A), "MET", result.exit.stderr);
	});

	void test("the other record is still required even with identical content", async () => {
		const result = await decide(["metadata.json"]);
		assert.equal(result.outcomeOf(A), "EVIDENCE_NOT_READ");
		assert.match(String(field(stepsOf("CODE")[0], "error")), /met_coverage_incomplete/u);
	});

	void test("citing only the staged string does not count as reading its record", async () => {
		const result = await decide(["metadata-alias.json"], titleCitation, []);
		assert.equal(result.outcomeOf(A), "EVIDENCE_NOT_READ");
		assert.match(String(field(stepsOf("CODE")[0], "error")), /met_coverage_incomplete/u);
	});

	void test("citing an extracted title requires its record even outside the declared sources", async () => {
		// The witness names a record of the same kind that the program did read.
		const other = { ...titleCitation, sourcePath: "evidence/metadata-alias.json" };
		const result = await decide(["metadata-alias.json"], other, []);
		assert.equal(result.outcomeOf(A), "EVIDENCE_NOT_READ");
		assert.match(String(field(stepsOf("CODE")[0], "error")), /met_coverage_incomplete/u);
	});
});

void test("code alone checks the captured record without a provider and cannot claim a model failure", async () => {
	const result = await attempt({
		withoutModel: [A, B],
		env: { PI_SESSION_LIMIT: "0" },
		change: (cwd) => rmSync(path.join(cwd, "pi-provider.json")),
		program: `
			const citation = await ctx.read("read-record", async (from) => {
				if (from.origin !== "REQUEST" || ctx.scope.kind !== "ITEM") throw new Error("wrong inputs");
				await from.evidence.record("metadata.json");
				return from.evidence.citeRecord("metadata.json", 1);
			});
			await ctx.each(ctx.assignments, async (a) => {
				if (a === ctx.assignments[0]) {
					await ctx.decide("decide", a, {
							outcome: "MET",
							summary: "Record found",
							explanation: "The record has a title.",
							citations: [citation],
							evidence: {},
						});
				} else throw new Error("no decision");
			});`,
	});
	assert.equal(result.exit.status, 0, result.exit.stderr);
	assert.deepEqual(result.asked, []);
	assert.deepEqual([A, B].map(result.outcomeOf), ["MET", "WORKFLOW_FAILED"]);
	assert.equal(field(result.coverageOf(A), "reads"), 1);
	assert.equal(field(result.staged.get(A), "stepPath"), stepsOf("CODE")[0]?.path);
});

void test("a scan gives the program its file and commit and refuses a citation outside its grants", async () => {
	const result = await attempt({
		scan: true,
		program: `
			await ctx.each(ctx.assignments, async (a) => {
				const citation = await ctx.read("read-record", async (from) => {
					const head = scm(from, "scm.file").head;
					if (ctx.scope.commit !== head.commit || from.scope.kind !== "SCAN")
						throw new Error("wrong scope");
					const path = from.scope.item.path;
					await head.read(path);
					return head.cite(path, 1);
				});
				if (a !== ctx.assignments[0]) citation.path = "Context.ts";
				await ctx.decide("decide", a, {
						outcome: "MET",
						summary: "Checked file",
						explanation: "The file has code.",
						citations: [citation],
						evidence: {},
					});
			});`,
	});
	assert.equal(result.exit.status, 0, result.exit.stderr);
	assert.deepEqual([A, B].map(result.outcomeOf), ["MET", "WORKFLOW_FAILED"]);
	assert.match(String(field(stepsOf("CODE")[1], "error")), /outside its frozen context/u);
	assert.partialDeepStrictEqual(field(result.staged.get(A), "candidate"), {
		citations: [{ path: FILE, commit: COMMIT }],
	});
});

void test("stores a changed answer as code, but does not let the program change coverage", async () => {
	const result = await attempt({
		change: (cwd) => {
			const folder = path.join(cwd, "inputs/workflows/0/prompts");
			mkdirSync(folder);
			writeFileSync(path.join(folder, "check.md"), "Check the login.");
		},
		program: `
			await ctx.each(ctx.assignments, async (a) => {
				const value = await ctx.review("check-practice", a, { prompt: "prompts/check.md" });
				if (a !== ctx.assignments[0]) value.coverage.reads = 42;
				await ctx.decide("decide", a, { ...value, summary: "Checked login" });
			});`,
	});
	assert.equal(result.exit.status, 0, result.exit.stderr);
	assert.deepEqual([A, B].map(result.outcomeOf), ["NOT_MET", "WORKFLOW_FAILED"]);
	assert.equal(field(result.staged.get(A), "stepPath"), stepsOf("CODE")[0]?.path);
	assert.equal(field(field(result.staged.get(A), "candidate"), "summary"), "Checked login");
	assert.partialDeepStrictEqual(result.coverageOf(A), { complete: true, reads: 1 });
	assert.deepEqual(
		stepsOf("CODE").map((s) => s.status),
		["SUCCEEDED", "FAILED"],
	);
});

void test("a program cannot load a prompt outside its package", async () => {
	const result = await attempt({
		program: `
			await ctx.each(ctx.assignments, async (a) => {
				const options = a === ctx.assignments[0] ? {} : { prompt: "../outside.md" };
				await ctx.review("check-practice", a, options);
			});`,
	});
	assert.deepEqual(result.asked, [A]);
	assert.deepEqual([A, B].map(result.outcomeOf), ["NOT_MET", "WORKFLOW_FAILED"]);
});

const withLinks = (slug: string) => ({
	slug,
	readsSources: ["scm.pull-request.core", "scm.pull-request.diff", "scm.linked-work-items"],
});
function unreadIssue(cwd: string) {
	writeFileSync(
		path.join(cwd, "evidence/linked_work_items.json"),
		JSON.stringify({
			workItems: [],
			otherRepositories: [{ reference: "org/lib#7", closing: true }],
		}),
	);
}

void test("the model can correct an unread issue claim without a captured link", async () => {
	const result = await attempt({
		program: REVIEW_ONLY,
		practices: [
			{ ...withLinks(A), session: { submits: [{ outcome: "NO_ACCESS" }, SESSION_CANDIDATE] } },
			{ slug: B },
		],
	});
	assert.deepEqual([A, B].map(result.outcomeOf), ["NOT_MET", "NOT_MET"], result.exit.stderr);
});
void test("an unread issue that the model reports ends only the practice that needs it", async () => {
	const options = {
		practices: [
			{ ...withLinks(A), session: { submits: [{ outcome: "NO_ACCESS" }] } },
			withLinks(B),
		],
		change: unreadIssue,
		program: REVIEW_ONLY,
	};
	const result = await attempt(options);
	assert.equal(result.exit.status, 0, result.exit.stderr);
	assert.deepEqual([A, B].map(result.outcomeOf), ["LINKED_WORK_NOT_ACCESSIBLE", "NOT_MET"]);
	assert.doesNotMatch(result.exit.stderr, /practice\.(?:not_reached|program_finished).*invalid=1/u);
	assert.deepEqual(stepsOf("AGENT")[0]?.output, { skipped: "no-access" });
	assert.doesNotMatch(result.report, /no-access/u);

	const refused = await attempt({ ...options, env: { PI_HOST_REFUSE_UNREAD: A } });
	assert.equal(refused.exit.status, 78, refused.exit.stderr);
	assert.equal(refused.outcomeOf(B), "NOT_MET");
});

const inFirstRound = (code: string) => `
	const { UnratedError } = await import("@hephaestus/practice-scripts");
	await ctx.each(ctx.assignments, async (assignment) => {
		if (assignment === ctx.assignments[0]) { ${code} }
		await ctx.review("check-practice", assignment);
	});`;

void describe("an unread issue that the program reports", () => {
	const THROWN = `throw new UnratedError("no-access", "the issue is in another repository");`;
	const inRead = inFirstRound(`await ctx.read("read-record", async () => { ${THROWN} });`);

	for (const [name, program, readSteps] of [
		["in its round", inFirstRound(THROWN), []],
		["in a read step", inRead, ["SOURCE_UNAVAILABLE"]],
	] as const) {
		void test(`${name} ends only the practice that needs it, without a model call`, async () => {
			const { exit, outcomeOf, asked, admitted } = await attempt({
				program,
				practices: [withLinks(A), withLinks(B)],
				change: unreadIssue,
			});
			assert.equal(exit.status, 0, exit.stderr);
			assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["LINKED_WORK_NOT_ACCESSIBLE", "NOT_MET"]);
			assert.deepEqual(asked, [B]);
			assert.equal(admitted, 1);
			assert.deepEqual(
				stepsOf("READ").map(({ reason }) => reason),
				readSteps,
			);
		});
	}

	// The server refuses the results of all practices for a claim that the capture does not support.
	for (const [name, staged] of [
		["the capture names no such issue", { practices: [withLinks(A), withLinks(B)] }],
		["the practice does not read linked issues", { change: unreadIssue }],
	] as const) {
		void test(`is a fault of the program when ${name}`, async () => {
			const { exit, outcomeOf } = await attempt({ program: inFirstRound(THROWN), ...staged });
			assert.equal(exit.status, 0, exit.stderr);
			assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["WORKFLOW_FAILED", "NOT_MET"]);
		});
	}
});

void describe("a child workflow", () => {
	const parts: AttemptOptions = {
		practices: [{ slug: A }],
		runs: [[A]],
		program: `
			await ctx.each(ctx.assignments, async () => {
				await ctx.workflow("child", "lib/child.ts", { part: "server" });
				await ctx.workflow("again", "lib/child.ts", { part: "webapp" });
			});`,
		child: `
			await ctx.read("read-record", (from) => from.evidence.record("metadata.json"));
			const context = [{ label: "Part", value: ctx.input.part }];
			await ctx.review("check-practice", ctx.assignments[0], { context });`,
	};

	void test("runs again in each attempt, and pays for no finished review again", async () => {
		const first = await attempt(parts);
		assert.equal(first.exit.status, 0, first.exit.stderr);
		assert.deepEqual(first.asked, [A, A]);
		assert.equal(first.outcomeOf(A), "NOT_MET");
		const [one, two] = stepsOf("AGENT").map((step) => step.path);
		assert.match(one ?? "", /\/child\[[0-9a-f]+\]\/check-practice\[/u);
		assert.match(two ?? "", /\/again\[[0-9a-f]+\]\/check-practice\[/u);
		// The last review of the practice is its result, with the reads of the whole package.
		assert.equal(field(first.staged.get(A), "stepPath"), two);
		assert.equal(field(first.coverageOf(A), "reads"), 3);

		const again = await attempt(parts);
		assert.equal(again.exit.status, 0, again.exit.stderr);
		assert.deepEqual(again.asked, []);
		assert.deepEqual(again.staged.get(A), first.staged.get(A));
	});

	void test("that fails ends only the practice of its round, and its error stays out of the log", async () => {
		const { exit, outcomeOf, asked } = await attempt({
			program: `
				await ctx.each(ctx.assignments, async (a) => {
					await ctx.review("check-practice", a);
					if (a === ctx.assignments[0]) await ctx.workflow("child", "lib/child.ts");
				});`,
			child: 'throw new Error("broken child");',
		});
		assert.equal(exit.status, 0, exit.stderr);
		assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["WORKFLOW_FAILED", "NOT_MET"]);
		assert.deepEqual(asked, [A, B]);
		assert.equal(stepsOf("WORKFLOW")[1]?.reason, "PROGRAM_FAILED");
		assert.doesNotMatch(exit.stderr, /broken child/u);
	});

	void test("whose process ends once gets the retry of its practice", async () => {
		const { exit, outcomeOf, asked } = await attempt({
			program: `
				await ctx.each(ctx.assignments, async () => {
					await ctx.workflow("child", "lib/child.ts", { open: ctx.assignments.length });
				});`,
			child: `
				const [assignment] = ctx.assignments;
				await ctx.review("check-practice", assignment);
				if (assignment.key === "key-of-${B}" && ctx.input.open > 1) process.exit(1);`,
		});
		assert.equal(exit.status, 0, exit.stderr);
		assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["NOT_MET", "NOT_MET"]);
		assert.deepEqual(asked, [A, B]);
		assert.ok(steps.every((step) => step.status === "SUCCEEDED"));
	});

	void test("that lost two model calls ends the practice as not checked", async () => {
		refusals.set(`package-${A}`, "CALL_UNKNOWN");
		const { exit, outcomeOf } = await attempt({
			program: 'await ctx.workflow("child", "lib/child.ts");',
			child: REVIEW_ONLY,
		});
		assert.equal(exit.status, 0, exit.stderr);
		assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["CALL_UNKNOWN", "NOT_MET"]);
	});

	void test("runs only the file that the package names for its step", async () => {
		const { asked, staged } = await attempt({
			...parts,
			program: `await ctx.workflow("child", "workflow.ts");`,
		});
		assert.deepEqual(asked, []);
		assert.equal(field(staged.get(A), "candidate"), undefined);
	});

	void test("ends at the deadline of its caller", async () => {
		const { staged, asked } = await attempt({
			...parts,
			child: "await new Promise(() => setInterval(() => {}, 1000));",
			env: { AGENT_BUDGET_MS: "12000" },
		});
		assert.equal(field(staged.get(A), "candidate"), undefined);
		assert.deepEqual(asked, []);
		assert.deepEqual(
			stepsOf("WORKFLOW").map((step) => step.reason),
			["TIMED_OUT", "TIMED_OUT"],
		);
	});
});

void test("a truncated or failed search fails the step even when the program catches it", async () => {
	await attempt({
		scan: true,
		change: (cwd) => writeFileSync(path.join(cwd, "repos/reviewed", FILE), "same\nsame\n"),
		program: `
			await ctx.each(ctx.assignments, async (a) => {
				await ctx.read("read-record", async (from) => {
					const head = scm(from, "scm.file").head;
					await head
						.grep(a === ctx.assignments[0] ? "same" : "[", { maxResults: 1 })
						.catch(() => undefined);
				});
			});`,
	});
	assert.deepEqual(
		stepsOf("READ").map((step) => step.status),
		["FAILED", "FAILED"],
	);
	assert.equal(stepsOf("READ")[0]?.reason, "LIMIT");
});

void test("a change to the outcome or a problem citation needs the program's own reads", async () => {
	const result = await attempt({
		program: `
			await ctx.each(ctx.assignments, async a => {
				const review = await ctx.review("check-practice", a);
				const citation = review.problems[0].citations[0];
				if (a === ctx.assignments[0]) {
					delete review.problems;
					review.outcome = "MET";
					review.citations = [citation];
				} else {
					review.problems[0].citations.push({
						...citation, path: "evidence/unread.json", sourcePath: "evidence/unread.json"
					});
				}
				await ctx.decide("decide", a, review);
			});`,
	});
	assert.deepEqual([A, B].map(result.outcomeOf), ["EVIDENCE_NOT_READ", "NOT_MET"]);
	assert.match(String(field(stepsOf("CODE")[0], "error")), /met_coverage_incomplete/u);
	assert.partialDeepStrictEqual(result.coverageOf(B), { complete: false, reads: 0, receipts: [] });
});

void test("a decision with an unsupported change basis ends the practice", async () => {
	const result = await attempt({
		scan: true,
		program: `
			await ctx.each(ctx.assignments, async a => {
				const citation = await ctx.read("read-record", async from => {
					const head = scm(from, "scm.file").head;
					await head.read(ctx.scope.item.path);
					return head.cite(ctx.scope.item.path, 1);
				});
				const decision = ${JSON.stringify(SESSION_CANDIDATE)};
				decision.problems[0].citations = [citation];
				decision.problems[0].basis = { type: "introduced", head: 0, explanation: "The change adds the call." };
				await ctx.decide("decide", a, decision);
			});`,
	});
	assert.match(String(field(stepsOf("CODE")[0], "error")), /basis_revision_unsupported/u);
	assert.equal(stepsOf("CODE")[0]?.reason, "INVALID_OUTPUT");
	assert.deepEqual([A, B].map(result.outcomeOf), ["WORKFLOW_FAILED", "WORKFLOW_FAILED"]);
});

void test("the contributor guide runs each practice in a child", async () => {
	const guide = readFileSync(
		new URL("../../../../../../docs/contributor/write-a-workflow.mdx", import.meta.url),
		"utf8",
	);
	const [, child, program] = guide.split("```ts\n").map((part) => part.split("```")[0] ?? "");
	assert.ok(child !== undefined && program !== undefined);
	const result = await attempt({
		change: (cwd) => {
			writeFileSync(path.join(cwd, "inputs/workflows/0/lib/child.ts"), child);
			writeFileSync(path.join(cwd, "inputs/workflows/0/workflow.ts"), program);
		},
	});
	assert.equal(result.exit.status, 0, result.exit.stderr);
	assert.deepEqual(result.asked, [A, B]);
	assert.deepEqual([A, B].map(result.outcomeOf), ["NOT_MET", "NOT_MET"]);
	assert.equal(stepsOf("WORKFLOW").length, 3);
});

void test("a workflow that needs a source which its practice does not declare gives no result", async () => {
	const result = await attempt({
		practices: [{ slug: A, readsSources: ["scm.pull-request.core"] }],
		runs: [[A]],
		withoutModel: [A],
		program: `
			const [a] = ctx.assignments;
			const citation = await ctx.read("read-record", async from => {
				await from.evidence.record("linked_work_items.json").catch(() => undefined);
				await from.evidence.record("metadata.json");
				return from.evidence.citeRecord("metadata.json", 1);
			});
			const decision = ${JSON.stringify(SESSION_CANDIDATE)};
			decision.problems[0].citations = [citation];
			await ctx.decide("decide", a, decision);`,
	});
	assert.equal(result.outcomeOf(A), "EVIDENCE_NOT_READ");
	assert.match(
		String(field(stepsOf("CODE")[0], "error")),
		/records that were not captured: .*linked_work_items\.json/u,
	);
	assert.equal(result.admitted, 0);
});

void test("a denied read is unread evidence, inside a round and in shared work", async () => {
	const denied = 'await ctx.read("read-record", from => from.evidence.record(".."));';
	for (const [program, outcomes] of [
		[
			`await ctx.each(ctx.assignments, async a => {
				if (a === ctx.assignments[0]) { ${denied} }
				await ctx.review("check-practice", a);
			});`,
			["EVIDENCE_NOT_READ", "NOT_MET"],
		],
		[denied, ["EVIDENCE_NOT_READ", "EVIDENCE_NOT_READ"]],
	] as const) {
		const result = await attempt({ program });
		assert.deepEqual([A, B].map(result.outcomeOf), outcomes);
		assert.equal(stepsOf("READ")[0]?.reason, "READ_DENIED");
	}
});

void test("code that rewords a review needs the records it asked for, and an unchanged review stays", async () => {
	const result = await attempt({
		program: `
			await ctx.each(ctx.assignments, async a => {
				await ctx.read("read-record", async from => {
					await from.evidence.record("linked_work_items.json").catch(() => undefined);
				});
				const review = await ctx.review("check-practice", a);
				await ctx.decide("decide", a, a === ctx.assignments[0]
					? { ...review, summary: "There are no linked issues" }
					: review);
			});`,
	});
	assert.deepEqual([A, B].map(result.outcomeOf), ["EVIDENCE_NOT_READ", "NOT_MET"]);
	assert.match(String(field(stepsOf("CODE")[0], "error")), /records that were not captured/u);
});

void test("a caught read prevents Met and a run of failures cannot seal", async () => {
	const met = {
		outcome: "MET",
		summary: "The title names the change",
		explanation: "The title says that the change adds a login.",
		citations: [{ path: "evidence/metadata.json", startLine: 1, quote: "Add login" }],
		evidence: {},
	};
	const result = await attempt({
		practices: [{ slug: A, session: { submits: [met] } }, { slug: B }],
		program: `
			await ctx.each(ctx.assignments, async a => {
				if (a === ctx.assignments[0]) {
					await ctx.read("read-record", async from => {
						await from.evidence.record("..").catch(() => undefined);
					});
					await ctx.review("check-practice", a);
				}
			});`,
	});
	assert.deepEqual([A, B].map(result.outcomeOf), ["EVIDENCE_NOT_READ", "WORKFLOW_FAILED"]);
	assert.match(result.report, /met_coverage_incomplete/u);
	assert.equal(result.exit.status, 1, result.exit.stderr);
	assert.equal(result.admitted, 0);
});

void test("the program and a stored review together can exceed the receipt limit", async () => {
	await lostInB();
	const stored = stepsOf("AGENT").find((step) => step.loopKey === `package-${A}`);
	const receipts = field(field(field(stored?.output, "candidate"), "coverage"), "receipts");
	assert.ok(Array.isArray(receipts));
	while (receipts.length < CANDIDATE_LIMITS.receipts) {
		receipts.push({
			sourceKind: "scm.repository.tree",
			sourcePath: "repos/primary/.git/HEAD",
			path: `src/File${String(receipts.length)}.java`,
			version: "a".repeat(40),
			status: "ABSENT",
		});
	}
	const { outcomeOf, asked } = await attempt();
	assert.deepEqual(asked, [B]);
	assert.deepEqual([A, B].map(outcomeOf), ["EVIDENCE_TOO_LARGE", "NOT_MET"]);
});
