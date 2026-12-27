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

import { ATTEMPT_ENDED } from "../../../main/resources/agent/pi-model-failure.ts";
import { reasonOfReview, stepReasonOf } from "../../../main/resources/agent/pi-workflow.ts";
import {
	UnratedError,
	z,
} from "../../../main/resources/agent/work/practice-scripts/lib/core/practice-script.ts";
import {
	capturedLines,
	field,
	runRunner,
	type SessionBehaviour,
	stagePractices,
	type StagedPractice,
} from "./program-host-runner.ts";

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
		ctx.answer(assignment, await ctx.review("check-practice", assignment, {
			context: [{ label: "Title", value: title ?? null }] }));
	});`;

const REVIEW_ONLY = `
	await ctx.each(ctx.assignments, async (assignment) => {
		ctx.answer(assignment, await ctx.review("check-practice", assignment));
	});`;

const sentSchema = z.looseObject({
	path: z.string(),
	kind: z.string(),
	loopKey: z.string().nullable(),
	workflowDigest: z.string(),
	inputDigest: z.string(),
	dependsOn: z.array(z.string()),
});
interface StoredStep extends z.infer<typeof sentSchema> {
	id: string;
	status: "RUNNING" | "SUCCEEDED" | "FAILED";
	reason?: unknown;
	output?: unknown;
}

/** The steps of one review job, as `ReviewSteps` of the server keeps them over its attempts. */
let steps: StoredStep[] = [];
/** The routes that the gateway drops without an answer. */
let lost: (step: StoredStep) => boolean = () => false;
/** The steps that come after the server ended the attempt. */
let late: (step: StoredStep) => boolean = () => false;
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
				const step: StoredStep = { ...sent, id: randomUUID(), status: "RUNNING" };
				if (lost(step)) {
					request.socket.destroy();
					return;
				}
				if (late(step)) {
					answer(response, 409, { detail: ATTEMPT_ENDED });
					return;
				}
				const done = steps.find((each) => each.path === sent.path && each.status === "SUCCEEDED");
				if (done !== undefined) {
					if (done.inputDigest !== sent.inputDigest) {
						answer(response, 409, { detail: "STEP_CHANGED" });
						return;
					}
					answer(response, 200, { stepId: done.id, done: true, output: done.output });
					return;
				}
				steps.push(step);
				answer(response, 200, { stepId: step.id, done: false, tryNumber: 1 });
				return;
			}
			const step = steps.find((each) => request.url?.endsWith(`/${each.id}/finish`) === true);
			assert.ok(step !== undefined);
			Object.assign(step, body);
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
	late = () => false;
});

interface AttemptOptions {
	program?: string;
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
	const cwd = realpathSync(mkdtempSync(path.join(tmpdir(), "pi-workflow-")));
	const checkOf = (slug: string) => `package-${options.sameCheck === true ? "check" : slug}`;
	try {
		stagePractices(cwd, options.practices ?? [{ slug: A }, { slug: B }]);
		for (const [place, slugs] of (options.runs ?? [[A, B]]).entries()) {
			const folder = path.join(cwd, "inputs/workflows", String(place));
			mkdirSync(folder, { recursive: true });
			writeFileSync(
				path.join(folder, "run.json"),
				JSON.stringify({
					packageKey: "linked-issue",
					packageDigest: DIGEST,
					identity: `identity-${place}`,
					steps: ["read-record", "check-practice"],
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
export default defineWorkflow(async (ctx) => {${options.program ?? PROGRAM}\n});\n`,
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
		assert.deepEqual([a.dependsOn, b.dependsOn], [[read.path], [read.path]]);
		assert.ok(steps.every((step) => step.workflowDigest === DIGEST));
		assert.deepEqual(root.output, { answered: 2, unknownAnswers: 0 });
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

	void test("gets no step with a name that its package does not list", async () => {
		const { exit, outcomeOf, asked, report } = await attempt({
			program: `
				await ctx.each(ctx.assignments, async (assignment) => {
					const step = assignment === ctx.assignments[0] ? "cart-loses-items" : "check-practice";
					ctx.answer(assignment, await ctx.review(step, assignment));
				});`,
		});
		assert.equal(exit.status, 0, exit.stderr);
		assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["EXECUTION_FAILED", "NOT_MET"]);
		assert.deepEqual(asked, [B]);
		assert.doesNotMatch(JSON.stringify(steps) + report + exit.stderr, /cart-loses-items/u);
	});

	void test("without inputs stays open, and the next attempt reviews it", async () => {
		const first = await attempt({ practices: [{ slug: A }, { slug: B, inputs: false }] });
		assert.equal(first.exit.status, 78, first.exit.stderr);
		assert.deepEqual([...first.staged.keys()], [A]);
		assert.equal(stepsOf("WORKFLOW")[0]?.status, "FAILED");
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
		assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["EXECUTION_FAILED", "NOT_MET"]);
		assert.deepEqual(asked, [B]);
		assert.deepEqual(
			stepsOf("AGENT").map((step) => step.loopKey),
			[`package-${B}`],
		);
	});

	for (const [reason, given] of [
		["ANSWER_MISSING", ""],
		["ANSWER_INVALID", `ctx.answer(a, { ...first, summary: "Mine." });`],
		["ANSWER_CONFLICT", `ctx.answer(a, first); ctx.answer(a, { ...first, summary: "Mine." });`],
	] as const) {
		void test(`ends with ${reason} beside the answer to the other one`, async () => {
			const { outcomeOf } = await attempt({
				program: `
				const [a, b] = ctx.assignments;
				const first = await ctx.review("check-practice", a);
				${given}
				ctx.answer(b, await ctx.review("check-practice", b));`,
			});
			assert.deepEqual([outcomeOf(A), outcomeOf(B)], [reason, "NOT_MET"]);
			assert.equal(stepsOf("WORKFLOW")[0]?.status, "SUCCEEDED");
		});
	}

	void test("keeps its answer when the program fails after it, and the open one goes on later", async () => {
		const first = await attempt({
			program: `
				const [a] = ctx.assignments;
				ctx.answer(a, await ctx.review("check-practice", a));
				throw new Error("broken program");`,
		});
		assert.equal(first.exit.status, 78, first.exit.stderr);
		assert.deepEqual([...first.staged.keys()], [A]);
		assert.equal(stepsOf("WORKFLOW")[0]?.status, "FAILED");

		// The second attempt has only the open practice, and it is the same run.
		const second = await attempt({ practices: [{ slug: B }], runs: [[B]], program: REVIEW_ONLY });
		assert.equal(second.exit.status, 0, second.exit.stderr);
		assert.deepEqual([...second.staged.keys()], [B]);
		const [failed, now] = stepsOf("WORKFLOW");
		assert.deepEqual([now?.path, now?.inputDigest], [failed?.path, failed?.inputDigest]);
	});
});

/** The sandbox is lost in the review of B. The review of A has ended, and its answer is not staged. */
async function lostInB(program?: string) {
	const { exit, staged, asked } = await attempt({ sessions: { [B]: "crash" }, program });
	assert.equal(exit.status, 2, exit.stderr);
	assert.deepEqual([[...staged.keys()], asked], [[], [A, B]]);
}

/** The program, whose read step first asks for these records in this order. */
const reading = (...names: string[]) =>
	PROGRAM.replace(
		"const record =",
		`for (const name of ${JSON.stringify(names)}) { await from.evidence.record(name); }
const record =`,
	);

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
			change: () => {
				steps = steps.filter((step) => step.kind === "AGENT");
			},
		});
		assert.equal(outcomeOf(B), "EXECUTION_FAILED");
		assert.deepEqual(asked, []);
	});

	void test("goes on when the reads of a step end in another order", async () => {
		await lostInB(reading("comments.json", "commits.json"));
		const read = stepsOf("READ")[0]?.output;
		assert.deepEqual(field(read, "notCaptured"), ["comments.json", "commits.json"]);
		const { outcomeOf, asked } = await attempt({
			program: reading("commits.json", "comments.json"),
		});
		assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["NOT_MET", "NOT_MET"]);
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

	void test("ends when a file that the program read is another one now", async () => {
		await lostInB();
		const { outcomeOf, asked } = await attempt({ change: changed });
		assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["EXECUTION_FAILED", "EXECUTION_FAILED"]);
		assert.deepEqual(asked, []);
	});

	void test("ends when the program asks for another review at the same place", async () => {
		await lostInB(REVIEW_ONLY);
		const { outcomeOf, asked } = await attempt({
			program: REVIEW_ONLY.replace(`assignment))`, `assignment, { directions: ["Look."] }))`),
		});
		assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["EXECUTION_FAILED", "EXECUTION_FAILED"]);
		assert.deepEqual(asked, []);
	});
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
const refusedIn = async (rule?: string, text = "rate limit", program = REVIEW_ONLY) =>
	attempt({
		program,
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

	void test("outside ctx.each leaves the other practice open, and the next attempt reviews only that one", async () => {
		const program = `
			for (const assignment of ctx.assignments) {
				ctx.answer(assignment, await ctx.review("check-practice", assignment));
			}`;
		const first = await refusedIn("PRACTICE_BUDGET", "", program);
		assert.deepEqual([...first.staged.keys()], [A], first.exit.stderr);
		assert.equal(first.outcomeOf(A), "BUDGET");
		assert.equal(first.admitted, 0);
		const next = await attempt({ program, practices: [{ slug: B }], runs: [[B]] });
		assert.equal(next.exit.status, 0, next.exit.stderr);
		assert.equal(next.outcomeOf(B), "NOT_MET");
	});

	for (const packaged of [true, false]) {
		void test(`for the limit of the only practice ends the review, ${packaged ? "with" : "without"} a package`, async () => {
			const { exit, outcomeOf, admitted } = await aloneRefused("PRACTICE_BUDGET", { packaged });
			assert.equal(exit.status, 0, exit.stderr);
			assert.equal(outcomeOf(A), "BUDGET");
			assert.equal(admitted, 1);
		});
	}

	void test("for the step of the only practice asks for another attempt, also after an answer", async () => {
		const { exit, staged, requests } = await aloneRefused("STEP_REFUSED", { answered: 1 });
		assert.equal(exit.status, 76, exit.stderr);
		assert.deepEqual([...staged.keys()], []);
		assert.equal(callsOfA(requests), 2);
	});

	void test("for its step ends that step alone, and its practice stays open", async () => {
		const { exit, staged, outcomeOf, requests } = await refusedIn("STEP_REFUSED");
		assert.equal(exit.status, 78, exit.stderr);
		assert.deepEqual([...staged.keys()], [B]);
		assert.equal(outcomeOf(B), "NOT_MET");
		assert.equal(callsOfA(requests), 1);
		assert.equal(stepsOf("AGENT")[0]?.reason, "PROGRAM_FAILED");
	});

	for (const rule of [undefined, "ANOTHER_RULE"]) {
		void test(`with ${rule ?? "no rule"} is a failure of the model`, async () => {
			const { staged, outcomeOf, exit } = await refusedIn(rule, "refused");
			assert.deepEqual([...staged.keys()], [B], exit.stderr);
			assert.equal(outcomeOf(B), "NOT_MET");
			assert.equal(stepsOf("AGENT")[0]?.reason, "MODEL_FAILED");
			assert.equal(exit.stderr.includes("refusal=ANOTHER_RULE"), rule !== undefined);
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
				ctx.answer(assignment, candidate);
			});`,
	});
	assert.equal(outcomeOf(A), "NOT_MET");
	assert.deepEqual(field(coverageOf(A), "receipts"), [receipt]);
});

void test("an attempt that ended between two reviews keeps the first answer and leaves the other one open", async () => {
	late = (step) => step.loopKey === `package-${B}`;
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

void test("a run of failures cannot seal", async () => {
	const { exit, outcomeOf, admitted } = await attempt({
		withoutModel: [A],
		program: `
			const [first, second] = ctx.assignments;
			ctx.answer(second, {});
			ctx.answer(first, await ctx.review("check-practice", first));`,
	});
	assert.deepEqual([outcomeOf(A), outcomeOf(B)], ["EXECUTION_FAILED", "ANSWER_INVALID"]);
	assert.equal(exit.status, 1, exit.stderr);
	assert.equal(admitted, 0);
});
