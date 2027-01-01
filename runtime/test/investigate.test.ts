import assert from "node:assert/strict";
import { test } from "node:test";
import { WorkflowError } from "#src/platform/runtime/channel.ts";
import type { Read, Target } from "#src/reviews/workflows/contract/review.ts";
import { conversation, investigate } from "#src/reviews/runs/investigate.ts";
import { answer, assess, read } from "#src/platform/runtime/schema.ts";

const pin = {
	work: "work",
	revision: "revision",
	asOf: "2026-01-01T00:00:00Z",
	manifest: { id: "m", digest: "m" },
};
const query = { op: "open", item: "work", part: "description" } as const;
const citation = { source: "s", revision: "r", from: 1, to: 2, quote: "one\n  two" };
const page = {
	...citation,
	text: "  one\n    two",
	plain: "",
	path: "a.ts",
	receipt: "r",
	id: "a",
};
const original: Read = {
	receipt: {
		id: "r",
		query,
		scope: "description",
		pin,
		status: "complete",
		omitted: [],
		matches: 1,
		total: 1,
		scanned: 1,
	},
	pages: [page],
};
const options = {
	prompt: "Check.",
	format: "answer" as const,
	schema: {},
	tools: {},
};
const say = (value: unknown) => ({ answer: JSON.stringify(value) });
const good = {
	kind: "checked",
	reason: "Checked.",
	evidence: [{ kind: "observed", statement: "One.", quotes: [citation] }],
};
const wrong = (statement: string) => ({
	kind: "observed",
	statement,
	quotes: [{ ...citation, source: "absent" }],
});
void test("the tool exposes its fields and repairs a malformed read without dispatching it", async () => {
	const queries: unknown[] = [];
	const result = await investigate(
		options,
		[original],
		async (request) => {
			queries.push(request);
			return original;
		},
		async (messages, index, tool) => {
			const schema = tool?.tools[0]?.function.parameters;
			assert.ok(schema?.properties?.judgment !== undefined);
			assert.ok(schema.properties.kind !== undefined);
			assert.deepEqual(
				tool?.tools.map((t) => t.function.name),
				["respond", "find", "open", "search", "follow"],
			);
			assert.equal(tool.tool_choice, "required");
			if (index === 0) {
				return say({ read: "untrusted-value" });
			}
			if (index === 1) {
				const message = messages.at(-1)?.content ?? "";
				assert.match(message, /read.*function.*op/u);
				assert.doesNotMatch(message, /untrusted-value/u);
				return say(query);
			}
			return say(good);
		},
	);
	assert.deepEqual(queries, [query]);
	assert.deepEqual(result.value, good);
});

void test("a judgment in a read request needs a fresh answer and cannot trigger a read", async () => {
	const result = await investigate(
		options,
		[original],
		async () => assert.fail("unexpected read"),
		async (messages, index, tool) => {
			if (index === 0) {
				return say({ op: "read", query: JSON.stringify(good) });
			}
			assert.equal(tool?.tools[0]?.function.parameters.properties?.query, undefined);
			assert.match(messages.at(-1)?.content ?? "", /answer only/u);
			assert.match(messages.at(-1)?.content ?? "", /omit op and query/u);
			return say(good);
		},
	);
	assert.deepEqual(result.value, good);
});

void test("a wrong quote after a malformed read still gets its correction", async () => {
	const said = [{ read: "x" }, { ...good, evidence: [wrong("One.")] }, good];
	const corrections: string[] = [];
	const result = await investigate(
		options,
		[original],
		async () => assert.fail("unexpected read"),
		async (messages, index) => {
			corrections.push(messages.at(-1)?.content ?? "");
			return say(said[index]);
		},
	);
	assert.deepEqual(result.value, good);
	assert.equal(corrections.length, 3);
	assert.match(corrections[2] ?? "", /BAD_QUOTE/u);
});
void test("a malformed read after a wrong quote does not end the answer", async () => {
	const said = [{ ...good, evidence: [wrong("One.")] }, { read: "x" }, good];
	const result = await investigate(
		options,
		[original],
		async () => assert.fail("unexpected read"),
		async (_, index) => say(said[index]),
	);
	assert.deepEqual(result.value, good);
});
void test("a correction names the field inside a claim, and says when the answer is no JSON", async () => {
	const evidence = [{ kind: "observed", statement: "One.", quotes: [{ ...citation, to: "2" }] }];
	for (const [first, expected] of [
		[{ answer: "Untrusted prose." }, /not one valid JSON value/u],
		[say({ ...good, evidence }), /evidence\.0\.quotes\.0\.to/u],
	] as const) {
		let correction = "";
		const result = await investigate(
			options,
			[original],
			async () => assert.fail("unexpected read"),
			async (messages, index) => {
				correction = messages.at(-1)?.content ?? "";
				return index === 0 ? first : say(good);
			},
		);
		assert.deepEqual(result.value, good);
		assert.match(correction, expected);
		assert.doesNotMatch(correction, /Untrusted prose/u);
	}
});
void test("a second malformed read ends the step", async () => {
	let attempts = 0;
	await assert.rejects(
		investigate(
			options,
			[original],
			async () => assert.fail("unexpected read"),
			async () => {
				attempts += 1;
				return say(attempts === 1 ? { read: query } : { query });
			},
		),
		{ message: "INVALID_ANSWER" },
	);
	assert.equal(attempts, 2);
});
void test("an answer that stops with nothing written is asked again for the answer only", async () => {
	const requests: string[] = [];
	const session = conversation();
	const result = await investigate(
		options,
		[original],
		async () => assert.fail("unexpected read"),
		async (messages, index) => {
			requests.push(JSON.stringify(messages));
			return index === 0 ? { partial: "" } : say(good);
		},
		undefined,
		session,
	);
	assert.equal(requests.length, 2);
	assert.match(requests[1] ?? "", /a.ts/u);
	assert.match(requests[1] ?? "", /answer only/iu);
	assert.deepEqual(result.value, good);
	assert.deepEqual(session.rejections, [
		{ attempt: 1, reason: "ANSWER_TOO_LONG", field: "answer" },
	]);
});
void test("two stops with nothing written end the step and an uncertain dispatch is never repeated", async () => {
	for (const reason of ["ANSWER_TOO_LONG", "UNCERTAIN"] as const) {
		let calls = 0;
		await assert.rejects(
			investigate(
				options,
				[original],
				async () => original,
				async () => {
					calls += 1;
					if (reason === "UNCERTAIN") {
						throw new WorkflowError(reason);
					}
					return { partial: "" };
				},
			),
			{ message: reason },
		);
		assert.equal(calls, reason === "ANSWER_TOO_LONG" ? 2 : 1);
	}
});
void test("an answer that stops at the output maximum continues as text and is joined", async () => {
	const full = JSON.stringify(good);
	const session = conversation();
	const result = await investigate(
		options,
		[original],
		async () => assert.fail("unexpected read"),
		async (messages, index, tool) => {
			if (index === 0) {
				assert.ok(tool !== undefined);
				return { partial: full.slice(0, 40) };
			}
			assert.equal(index, 1);
			assert.equal(tool, undefined);
			assert.deepEqual(messages.at(-2), { role: "assistant", content: full.slice(0, 40) });
			assert.match(messages.at(-1)?.content ?? "", /Continue at the exact character/u);
			return { answer: full.slice(40) };
		},
		undefined,
		session,
	);
	assert.deepEqual(result.value, good);
	assert.equal(session.calls, 2);
	assert.deepEqual(
		session.messages.map((message) => message.role),
		["user", "assistant"],
	);
	assert.equal(session.messages[1]?.content, full);
});
void test("a continuation that writes nothing starts the answer again without the old piece", async () => {
	const full = JSON.stringify(good);
	const replies = [{ partial: full.slice(0, 40) }, { partial: "" }, { answer: full }];
	const result = await investigate(
		options,
		[original],
		async () => assert.fail("unexpected read"),
		async (messages, index) => {
			if (index === 2) {
				assert.equal(messages.length, 1);
			}
			return replies[index] ?? assert.fail("unexpected call");
		},
	);
	assert.deepEqual(result.value, good);
});
void test("citation repair stays in the same conversation with the read, bad answer and verified observations", async () => {
	const prompts: string[] = [];
	const bad = {
		...good,
		evidence: [
			...good.evidence,
			{ kind: "observed", statement: "wrong", quotes: [{ ...citation, source: "wrong" }] },
		],
	};
	const responses = [query, bad, good];
	const result = await investigate(
		options,
		[],
		async () => original,
		async (messages) => {
			prompts.push(JSON.stringify(messages));
			return say(responses.shift());
		},
	);
	const last = prompts.at(-1) ?? "";
	assert.match(last, /a.ts/u);
	assert.match(last, /assistant/u);
	assert.match(last, /wrong/u);
	assert.match(last, /BAD_QUOTE/u);
	assert.doesNotMatch(last, /Save observations|drop|note/u);
	assert.equal(result.observations[0]?.statement, "One.");
	assert.deepEqual(result.value, good);
});
void test("a workflow check reopens the same agent and cannot reset the allowance of the workflow", async () => {
	const state = conversation();
	const prompts: string[] = [];
	const run = async (correction?: string) =>
		investigate(
			{ ...options, tools: { maxCalls: 2 }, correction },
			[original],
			async () => original,
			async (messages) => {
				prompts.push(JSON.stringify(messages));
				return say(good);
			},
			undefined,
			state,
		);
	await run();
	await run("Please check the author.");
	assert.match(prompts.at(-1) ?? "", /Checked\./u);
	assert.match(prompts.at(-1) ?? "", /check the author/u);
	await assert.rejects(run("again"), /RESOURCE_LIMIT/u);
	assert.equal(prompts.length, 2);
});
void test("a read outside the allowlist and a spent allowance of the workflow cannot reach Work", async () => {
	let reads = 0;
	let calls = 0;
	const work = async () => {
		reads += 1;
		return original;
	};
	const ask = async () => {
		calls += 1;
		return say(query);
	};
	await assert.rejects(
		investigate({ ...options, tools: { allow: ["search"] } }, [], work, ask),
		/INVALID_ANSWER/u,
	);
	assert.equal(calls, 2);
	await assert.rejects(
		investigate({ ...options, tools: { maxInputTokens: 1 } }, [], work, ask),
		/RESOURCE_LIMIT/u,
	);
	await assert.rejects(investigate({ ...options, tools: false }, [], work, ask), /INVALID_ANSWER/u);
	assert.equal(reads, 0);
	assert.equal(calls, 4);
});
void test("an investigation has no call limit of its own", async () => {
	const queries: unknown[] = [];
	const session = conversation();
	const result = await investigate(
		options,
		[original],
		async (request) => {
			queries.push(request);
			return original;
		},
		async (_messages, index) =>
			index < 30
				? say({ op: "open", item: "work", part: "files", member: String(index + 1) })
				: say(good),
		undefined,
		session,
	);
	assert.equal(queries.length, 30);
	assert.equal(session.calls, 31);
	assert.deepEqual(result.value, good);
});
void test("the same read gets a correction the second time and forces the answer the third time", async () => {
	let reads = 0;
	const requests: string[] = [];
	const result = await investigate(
		options,
		[original],
		async () => {
			reads += 1;
			return original;
		},
		async (messages, index, tool) => {
			requests.push(messages.at(-1)?.content ?? "");
			const canRead = tool?.tools.some((t) => t.function.name === "open");
			assert.equal(canRead, index < 3);
			return index < 3 ? say(query) : say(good);
		},
	);
	assert.equal(reads, 1);
	assert.equal(requests.length, 4);
	assert.match(requests[2] ?? "", /already have the result of this read/u);
	assert.doesNotMatch(requests[2] ?? "", /answer only/u);
	assert.match(requests[3] ?? "", /answer only/u);
	assert.deepEqual(result.value, good);
});
void test("a conversation above the request size gives up its oldest read and keeps its quotes", async () => {
	const session = conversation();
	const sizes: number[] = [];
	const result = await investigate(
		options,
		[original],
		async (_query, index) => ({
			...original,
			pages: [{ ...page, source: `large-${index}`, text: "x".repeat(200_000) }],
		}),
		async (messages, index) => {
			sizes.push(JSON.stringify(messages).length);
			return index < 3
				? say({ op: "open", item: "work", part: "files", member: String(index + 1) })
				: say(good);
		},
		undefined,
		session,
	);
	assert.ok(sizes.every((size) => size < 512_000));
	assert.match(session.messages[2]?.content ?? "", /left the conversation/u);
	assert.doesNotMatch(session.messages[4]?.content ?? "", /left the conversation/u);
	assert.equal(session.reads.length, 4);
	assert.deepEqual(result.value, good);
});
void test("corrections continue while an answer has fewer faults", async () => {
	const session = conversation();
	const drafts = [3, 2, 0].map((faults) => ({
		...good,
		evidence: [...good.evidence, ...Array.from({ length: faults }, (_, i) => wrong(`Bad ${i}.`))],
	}));
	const result = await investigate(
		options,
		[original],
		async () => assert.fail("unexpected read"),
		async (_messages, index) => say(drafts[index]),
		undefined,
		session,
	);
	assert.equal(session.calls, 3);
	assert.deepEqual(
		session.rejections.map((r) => r.attempt),
		[1, 1, 1, 2, 2],
	);
	assert.deepEqual(result.value, good);
});
void test("an answer that does not improve returns the verified claims of the best answer", async () => {
	const session = conversation();
	const first = { kind: "observed", statement: "First.", quotes: [citation] };
	const second = { kind: "observed", statement: "Second.", quotes: [citation] };
	const drafts = [first, second].map((claim) => ({
		...good,
		evidence: [wrong("Bad one."), claim, wrong("Bad two.")],
	}));
	const result = await investigate(
		options,
		[original],
		async () => assert.fail("unexpected read"),
		async (_messages, index) => say(drafts[index] ?? assert.fail("unexpected call")),
		undefined,
		session,
	);
	assert.equal(session.calls, 2);
	assert.deepEqual(result.value, { ...good, evidence: [first] });
	assert.doesNotMatch(JSON.stringify(result.value), /absent|Bad/u);
	assert.deepEqual(
		session.rejections.map((r) => [r.attempt, r.reason, r.field]),
		[
			[1, "BAD_QUOTE", "evidence.0.quotes"],
			[1, "BAD_QUOTE", "evidence.2.quotes"],
			[2, "BAD_QUOTE", "evidence.0.quotes"],
			[2, "BAD_QUOTE", "evidence.2.quotes"],
		],
	);
});
void test("an answer with no verified claim never becomes a result", async () => {
	const session = conversation();
	await assert.rejects(
		investigate(
			options,
			[original],
			async () => assert.fail("unexpected read"),
			async () => say({ ...good, evidence: [wrong("Bad.")] }),
			undefined,
			session,
		),
		{ message: "BAD_QUOTE" },
	);
	assert.equal(session.calls, 2);
	assert.equal(session.failure?.reason, "BAD_QUOTE");
});
void test("a malformed judgment gets a field-specific correction without copying the draft", async () => {
	const requests: string[] = [];
	const session = conversation();
	const result = await investigate(
		options,
		[original],
		async () => assert.fail("unexpected read"),
		async (messages, index) => {
			requests.push(messages.at(-1)?.content ?? "");
			if (index === 0) {
				return say({
					kind: "check",
					judgment: { outcome: "MET", extra: "untrusted draft" },
				});
			}
			return say(good);
		},
		undefined,
		session,
	);
	assert.deepEqual(result.value, good);
	assert.equal(requests.length, 2);
	assert.deepEqual(session.rejections, [
		{ attempt: 1, reason: "INVALID_ANSWER", field: "judgment.summary" },
		{ attempt: 1, reason: "INVALID_ANSWER", field: "judgment.evidence" },
	]);
	assert.deepEqual(
		session.turns.map((t) => t.instructions),
		requests,
	);
	assert.match(session.turns[0]?.answer ?? "", /untrusted draft/u);
	assert.deepEqual(
		session.turns.map((t) => t.rejected),
		[
			[
				{ reason: "INVALID_ANSWER", field: "judgment.summary" },
				{ reason: "INVALID_ANSWER", field: "judgment.evidence" },
			],
			undefined,
		],
	);
	assert.match(requests[1] ?? "", /judgment\.summary/u);
	assert.doesNotMatch(requests[1] ?? "", /untrusted draft/u);
});
void test("a summary holds 255 characters and the correction names the field and the limit", async () => {
	const summary = "a".repeat(255);
	const judgment = { outcome: "MET", summary, evidence: good.evidence };
	const valid = { kind: "check", judgment };
	const session = conversation();
	const result = await investigate(
		options,
		[original],
		async () => assert.fail("unexpected read"),
		async (messages, index) => {
			if (index === 0) {
				return say({ ...valid, judgment: { ...judgment, summary: `${summary}x` } });
			}
			assert.match(messages.at(-1)?.content ?? "", /judgment\.summary: at most 255 characters/u);
			return say(valid);
		},
		undefined,
		session,
	);
	assert.deepEqual(result.value, valid);
	assert.equal(session.calls, 2);
	const claim = { ...good.evidence[0], statement: "x".repeat(4000) };
	const accepted = (evidence: object[]) =>
		answer.safeParse({ ...valid, judgment: { ...judgment, evidence } }).success;
	assert.ok(accepted([claim, claim, claim]));
	assert.ok(!accepted([{ ...claim, statement: `${claim.statement}x` }]));
	assert.ok(!accepted([{ ...claim, quotes: [{ ...citation, quote: "x".repeat(4097) }] }]));
	assert.ok(!accepted([{ ...claim, statement: "bad\0text" }]));
	const problem = (statement: string) =>
		answer.safeParse({
			kind: "check",
			judgment: {
				outcome: "NOT_MET",
				summary,
				findings: [{ ...claim, statement, severity: "MAJOR" }],
			},
		}).success;
	assert.ok(problem(summary));
	assert.ok(!problem(`${summary}x`));
});
void test("a quote from a different revision triggers one correction", async () => {
	let calls = 0;
	const result = await investigate(
		options,
		[original],
		async () => original,
		async () =>
			say(
				(calls += 1) === 1
					? {
							...good,
							evidence: [{ ...good.evidence[0], quotes: [{ ...citation, revision: "stale" }] }],
						}
					: good,
			),
	);
	assert.equal(calls, 2);
	assert.deepEqual(result.value, good);
});
void test("a model gives no reason that states what the platform did", async () => {
	for (const wrongAnswer of [
		{ kind: "unchecked", reason: "ERASED" },
		{ kind: "partial", missing: [{ reason: "WITHHELD" }] },
	]) {
		const requests: string[] = [];
		const result = await investigate(
			options,
			[original],
			async () => original,
			async (messages) => {
				requests.push(messages.at(-1)?.content ?? "");
				return say(requests.length === 1 ? wrongAnswer : good);
			},
		);
		assert.equal(requests.length, 2);
		assert.deepEqual(result.value, good);
	}
	const open = { kind: "unchecked", reason: "INCOMPLETE" };
	const result = await investigate(
		options,
		[original],
		async () => original,
		async () => say(open),
	);
	assert.deepEqual(result.value, open);
});
void test("only the chosen host pages are visible to a model", async () => {
	const { selectPages } = await import("#src/reviews/runs/investigate.ts");
	const full = { ...original, pages: [page, { ...page, id: "b", text: "different" }] };
	assert.deepEqual(selectPages([full], { receipt: "r", pages: [page] }), original);
	const selected = selectPages([full], { receipt: "r", pages: [{ id: page.id, from: 2, to: 2 }] });
	assert.equal(selected.pages[0]?.text, "    two");
	assert.throws(
		() => selectPages([full], { receipt: "r", pages: [{ ...page, to: 3 }] }),
		/UNAVAILABLE/u,
	);
	assert.throws(() => selectPages([full], { receipt: "other", pages: [page] }), /UNAVAILABLE/u);
	assert.throws(
		() => selectPages([full], { receipt: "r", pages: [{ ...page, id: "c" }] }),
		/UNAVAILABLE/u,
	);
});

void test("a diff presents exact citation coordinates both initially and after a read", async () => {
	const text = "355\t+\tif (changed) {\n356\t+\t  check();";
	const diff = {
		...original,
		pages: [{ ...page, from: 12, to: 13, text, plain: text }],
	};
	const requests: string[] = [];
	await investigate(
		options,
		[diff],
		async () => diff,
		async (messages, index) => {
			requests.push(messages.at(-1)?.content ?? "");
			if (index === 0) {
				return say(query);
			}
			return say({
				...good,
				evidence: [
					{
						kind: "observed",
						statement: "Checked.",
						quotes: [{ ...citation, from: 12, to: 13, quote: text }],
					},
				],
			});
		},
	);
	assert.equal(requests.length, 2);
	for (const request of requests) {
		assert.ok(
			request.includes(
				JSON.stringify([
					[12, "355\t+\tif (changed) {"],
					[13, "356\t+\t  check();"],
				]),
			),
		);
	}
});
const changeTarget = {
	id: "t",
	practice: {
		key: "tests",
		version: "1",
		name: "Include tests",
		text: "Include new tests.",
		whatCountsHere: "",
		required: ["change"],
	},
	about: { kind: "work" },
	problems: [],
} satisfies Target;
const change: Read = {
	...original,
	receipt: {
		...original.receipt,
		scope: "change",
		query: { op: "open", item: "work", part: "change" },
	},
};
void test("a complete change asks for a verdict with single-line observations and pins the cited page", async () => {
	const observed = {
		page: 1,
		quote: "two",
		statement: "The change includes a test.",
	};
	const responses = [{ ...observed, quote: "not there" }, observed];
	const session = conversation();
	const result = await investigate(
		{ ...options, tools: false },
		[change],
		async () => assert.fail("unexpected read"),
		async (messages, index, tool) => {
			const schema = tool?.tools[0]?.function.parameters;
			assert.ok(schema?.properties?.outcome !== undefined);
			assert.ok(schema.properties.observations !== undefined);
			assert.doesNotMatch(JSON.stringify(schema), /"query"/u);
			assert.match(messages[0]?.content ?? "", /Include new tests/u);
			if (index === 1) {
				assert.match(messages.at(-1)?.content ?? "", /BAD_QUOTE/u);
			}
			return say({
				outcome: "MET",
				summary: "It has a test.",
				observations: [responses[index]],
			});
		},
		changeTarget,
		session,
	);
	assert.deepEqual(result.value, {
		kind: "check",
		judgment: {
			outcome: "MET",
			summary: "It has a test.",
			evidence: [
				{
					kind: "observed",
					statement: observed.statement,
					quotes: [{ source: "s", revision: "r", from: 2, to: 2, quote: "two" }],
				},
			],
		},
	});
	assert.equal(session.calls, 2);
});

void test("a change asks for severity on each problem and repairs a missing one", async () => {
	const observation = { page: 1, quote: "two", statement: "There is no reason." };
	const result = await investigate(
		{ ...options, tools: false },
		[change],
		async () => assert.fail("unexpected read"),
		async (messages, index, tool) => {
			const schema = tool?.tools[0]?.function.parameters;
			assert.ok(schema?.properties?.outcome !== undefined);
			assert.equal(schema.properties.query, undefined);
			assert.equal(schema.oneOf, undefined);
			assert.match(JSON.stringify(schema), /"TRIVIAL","MINOR","MAJOR","CRITICAL"/u);
			if (index === 1) {
				assert.match(
					messages.at(-1)?.content ?? "",
					/observations\.0\.severity.*NOT_MET.*TRIVIAL.*MINOR.*MAJOR.*CRITICAL/u,
				);
			}
			return say({
				outcome: "NOT_MET",
				summary: "Explain the reason.",
				observations: [index === 0 ? observation : { ...observation, severity: "MINOR" }],
			});
		},
		changeTarget,
	);
	const parsed = answer.parse(result.value);
	assert.ok(parsed.kind === "check" && parsed.judgment.outcome === "NOT_MET");
	assert.equal(parsed.judgment.findings[0].severity, "MINOR");
});

void test("a Met observation drops an extra severity and an unknown key without a correction on either answer format", async () => {
	for (const compact of [false, true]) {
		const session = conversation();
		const evidence = {
			kind: "observed",
			statement: "It has a test.",
			severity: "MAJOR",
			note: "unknown",
			quotes: [citation],
		};
		const raw = compact
			? {
					outcome: "MET",
					summary: "Checked.",
					observations: [
						{
							page: 1,
							quote: "two",
							statement: evidence.statement,
							severity: evidence.severity,
							note: evidence.note,
						},
					],
				}
			: { kind: "check", judgment: { outcome: "MET", summary: "Checked.", evidence: [evidence] } };
		const result = await investigate(
			{ ...options, tools: false },
			[compact ? change : original],
			async () => assert.fail("unexpected read"),
			async () => say(raw),
			compact ? changeTarget : undefined,
			session,
		);
		assert.equal(session.calls, 1);
		assert.deepEqual(session.rejections, []);
		assert.doesNotMatch(JSON.stringify(result.value), /severity|note/u);
	}
});
void test("a rejected decision identifies the field without changing the model answer", async () => {
	const observation = { page: 1, quote: "two", statement: "The change has a test." };
	const valid = { outcome: "MET", summary: "It has a test.", observations: [observation] };
	for (const [raw, field] of [
		[{ ...valid, observations: [{ ...observation, quote: "invented" }] }, "observations.0.quote"],
		[{ ...valid, observations: [{ ...observation, quote: "o" }] }, "observations.0.quote"],
		[{ ...valid, observations: [{ ...observation, page: 2 }] }, "observations.0.page"],
		[{ ...valid, summary: "x".repeat(256) }, "summary"],
		[{ summary: "Missing outcome", observations: [observation] }, "outcome"],
		[{ ...valid, outcome: "NOT_MET" }, "observations.0.severity"],
		[
			{
				...valid,
				outcome: "NOT_MET",
				observations: [{ ...observation, severity: "MINOR", statement: "x".repeat(256) }],
			},
			"observations.0.statement",
		],
	] as const) {
		const session = conversation();
		await assert.rejects(
			investigate(
				{ ...options, tools: false },
				[change],
				async () => assert.fail("unexpected read"),
				async () => say(raw),
				changeTarget,
				session,
			),
			{ message: field.endsWith(".quote") ? "BAD_QUOTE" : "INVALID_ANSWER" },
		);
		assert.deepEqual(
			session.rejections.map((r) => [r.attempt, r.field]),
			[
				[1, field],
				[2, field],
			],
		);
		assert.equal(session.failure?.answer, JSON.stringify(raw));
	}
});

void test("a complete change and description distinguish no closing links from an omitted source", async () => {
	const issues: Read = {
		receipt: {
			...original.receipt,
			id: "closes",
			scope: "closes",
			query: { op: "follow", item: "work", part: "description", relation: "closes" },
			matches: 0,
			scanned: 0,
			total: 0,
		},
		pages: [],
	};
	const about = {
		...changeTarget,
		practice: { ...changeTarget.practice, required: ["description", "change", "closes"] },
	} satisfies Target;
	const description = {
		...original,
		pages: [{ ...page, path: "item/description.md", text: "Adjust the parser." }],
	};
	const result = await investigate(
		{ ...options, tools: false },
		[description, change, issues],
		async () => assert.fail("unexpected read"),
		async (messages, _index, model) => {
			assert.ok(model?.tools[0]?.function.parameters.properties?.observations !== undefined);
			assert.match(messages[0]?.content ?? "", /closes: complete, 0 entries/u);
			return say({
				outcome: "DOES_NOT_APPLY",
				summary: "The change closes no issue.",
				observations: [
					{
						page: 1,
						quote: "Adjust the parser.",
						statement: "The description covers a parser adjustment.",
					},
				],
			});
		},
		about,
	);
	assert.equal(answer.parse(result.value).kind, "check");
});

void test("one encoded judgment is parsed and still needs verified quotes", async () => {
	const judgment = { outcome: "MET", summary: "OK", evidence: good.evidence };
	for (const text of [
		JSON.stringify(judgment),
		JSON.stringify(JSON.stringify(judgment)),
		`${JSON.stringify(judgment)} trailing`,
		JSON.stringify(judgment).replace("one", "fake"),
	]) {
		const session = conversation();
		const result = await investigate(
			options,
			[original],
			async () => assert.fail(),
			async (_messages, index) =>
				index === 0 ? say({ kind: "check", judgment: text }) : say(good),
			undefined,
			session,
		);
		if (text === JSON.stringify(judgment)) {
			assert.deepEqual(result.value, { kind: "check", judgment });
			assert.equal(session.calls, 1);
		} else {
			assert.equal(session.calls, 2);
			assert.deepEqual(result.value, good);
		}
	}
});
void test("a missing reference cites the verified empty search without an unrelated line", async () => {
	const receipt = {
		...original.receipt,
		id: "no-reference",
		scope: "closes",
		query: { op: "follow", item: "work", part: "description", relation: "closes" },
		matches: 0,
	} satisfies Read["receipt"];
	const draft = {
		outcome: "NOT_MET",
		summary: "Link the issue.",
		observations: [
			{
				missing: "closes",
				statement: "The description does not close an issue.",
				severity: "MINOR",
			},
		],
	};
	const ask = async () => say(draft);
	const result = await investigate(
		{ ...options, tools: false },
		[change, { receipt, pages: [] }],
		async () => assert.fail(),
		ask,
		changeTarget,
	);
	const value = answer.parse(result.value);
	assert.ok(value.kind === "check" && value.judgment.outcome === "NOT_MET");
	assert.deepEqual(value.judgment.findings[0], {
		kind: "missing",
		expected: "closes",
		scope: "closes",
		search: receipt,
		quotes: [],
		statement: draft.observations[0]?.statement,
		severity: "MINOR",
	});
	const finding = value.judgment.findings[0];
	assert.equal(finding.kind, "missing");
	assert.deepEqual(assess(value, [{ receipt, pages: [] }]).faults, []);
	for (const invalid of [
		{ scope: "description" },
		{ expected: "other" },
		{ search: { ...receipt, query: { ...receipt.query, incoming: true } } },
		{ search: { ...receipt, query: { ...receipt.query, cursor: "next" } } },
	]) {
		const candidate = { ...finding, ...invalid };
		const bad: unknown = { kind: "check", judgment: { ...value.judgment, findings: [candidate] } };
		assert.equal(
			assess(bad, [{ receipt: invalid.search ?? receipt, pages: [] }]).faults[0]?.reason,
			"UNPROVEN_ABSENCE",
		);
	}
	await assert.rejects(
		investigate(
			{ ...options, tools: false },
			[change],
			async () => assert.fail(),
			ask,
			changeTarget,
		),
		/INVALID_ANSWER/u,
	);
});

void test("a short citation selects only the numbered page, even with repeated paths", async () => {
	const second = { ...page, source: "second", text: "separate line", from: 55, to: 55 };
	const session = conversation();
	const result = await investigate(
		{ ...options, tools: false },
		[{ ...change, pages: [page, second] }],
		async () => assert.fail(),
		async (messages, index) => {
			assert.match(messages[0]?.content ?? "", /Page 2 .*a\.ts/u);
			return say({
				outcome: "MET",
				summary: "Checked.",
				observations: [{ page: index + 1, quote: "separate line", statement: "Separate." }],
			});
		},
		changeTarget,
		session,
	);
	assert.deepEqual(session.rejections, [
		{ attempt: 1, reason: "BAD_QUOTE", field: "observations.0.quote" },
	]);
	const accepted = answer.parse(result.value);
	assert.ok(accepted.kind === "check" && accepted.judgment.outcome === "MET");
	assert.deepEqual(accepted.judgment.evidence[0].quotes, [
		{ source: "second", revision: "r", from: 55, to: 55, quote: "separate line" },
	]);
});

void test("an encoded array still needs valid JSON and a checked citation", async () => {
	const observations = [{ page: 1, quote: "two", statement: "Checked." }];
	const encoded = JSON.stringify(observations);
	for (const first of [
		encoded,
		encoded.slice(0, -1),
		JSON.stringify(encoded),
		encoded.replace("two", "invented"),
	]) {
		const session = conversation();
		const result = await investigate(
			{ ...options, tools: false },
			[change],
			async () => assert.fail(),
			async (messages, index) => {
				if (index === 1 && !first.includes("invented")) {
					assert.match(messages.at(-1)?.content ?? "", /array.*string/u);
				}
				return say({
					outcome: "MET",
					summary: "Checked.",
					observations: index === 0 ? first : observations,
				});
			},
			changeTarget,
			session,
		);
		assert.equal(session.calls, first === encoded ? 1 : 2);
		assert.doesNotMatch(JSON.stringify(result.value), /invented/u);
		assert.equal(answer.parse(result.value).kind, "check");
		if (first.includes("invented")) {
			assert.equal(session.rejections[0]?.reason, "BAD_QUOTE");
		}
	}
});

void test("a problem statement of 168 characters and a summary of 200 characters need no correction", async () => {
	const session = conversation();
	const result = await investigate(
		{ ...options, tools: false },
		[change],
		async () => assert.fail(),
		async () =>
			say({
				outcome: "NOT_MET",
				summary: "s".repeat(200),
				observations: [{ page: 1, quote: "two", severity: "MINOR", statement: "x".repeat(168) }],
			}),
		changeTarget,
		session,
	);
	assert.equal(session.calls, 1);
	assert.deepEqual(session.rejections, []);
	const parsed = answer.parse(result.value);
	assert.ok(parsed.kind === "check" && parsed.judgment.outcome === "NOT_MET");
	assert.equal(parsed.judgment.summary.length, 200);
	assert.equal(parsed.judgment.findings[0].statement.length, 168);
});
const tooLongOnce = (index: number, short: string) => (index === 0 ? "x".repeat(300) : short);
void test("a correction names the field, the limit and the actual length, then the shorter text is accepted", async () => {
	for (const field of ["summary", "observations.0.statement"] as const) {
		const session = conversation();
		const result = await investigate(
			{ ...options, tools: false },
			[change],
			async () => assert.fail(),
			async (messages, index) => {
				if (index === 1) {
					const told = messages.at(-1)?.content ?? "";
					assert.ok(told.includes(`${field}: at most 255 characters.`));
					assert.equal(told.includes("It has 300 characters."), field !== "summary");
				}
				return say({
					outcome: "NOT_MET",
					summary: field === "summary" ? tooLongOnce(index, "Fix it.") : "Fix it.",
					observations: [
						{
							page: 1,
							quote: "two",
							severity: "MINOR",
							statement: field === "summary" ? "Too long." : tooLongOnce(index, "Too long."),
						},
					],
				});
			},
			changeTarget,
			session,
		);
		assert.deepEqual(session.rejections, [{ attempt: 1, field, reason: "TOO_LONG" }]);
		assert.equal(session.calls, 2);
		assert.doesNotMatch(JSON.stringify(result.value), /x{300}/u);
	}
});

// The next cases repeat stored answers that once ended a check. The text is invented.
// Only the structure and the lengths follow the stored answers.
const fill = (seed: string, length: number) =>
	seed.repeat(Math.ceil(length / seed.length)).slice(0, length);
function pagesWith(count: number, quoted: Record<number, string>) {
	return Array.from({ length: count }, (_, i) => ({
		...page,
		id: `page-${i + 1}`,
		source: `source-${i + 1}`,
		path: `src/file-${i + 1}.ts`,
		from: 1,
		to: 2,
		text: `${quoted[i + 1] ?? `Filler line of file ${i + 1}.`}\nreturn ${i + 1};`,
	}));
}
void test("a decision with keys of another outcome is accepted and the extra keys are dropped", async () => {
	for (const stored of [
		{
			outcome: "MET",
			summary: 125,
			extra: { question: 60 },
			observations: [
				{ page: 13, quote: 88, statement: 150 },
				{ page: 17, quote: 65, statement: 146 },
			],
		},
		{
			outcome: "DOES_NOT_APPLY",
			summary: 102,
			extra: { question: 94, settledBy: 261 },
			observations: [
				{ page: 1, quote: 45, statement: 148 },
				{ page: 19, quote: 55, statement: 117 },
			],
		},
	]) {
		const observations = stored.observations.map((o) => ({
			page: o.page,
			quote: fill(`The handler on page ${o.page} checks its input. `, o.quote).trimEnd(),
			statement: fill("This line shows the behavior that the practice asks for. ", o.statement),
		}));
		const pages = pagesWith(19, Object.fromEntries(observations.map((o) => [o.page, o.quote])));
		const extra = Object.fromEntries(
			Object.entries(stored.extra).map(([key, length]: [string, number]) => [
				key,
				fill("Which case applies? ", length),
			]),
		);
		const session = conversation();
		const result = await investigate(
			{ ...options, tools: false },
			[{ ...change, pages }],
			async () => assert.fail("unexpected read"),
			async () =>
				say({
					...extra,
					outcome: stored.outcome,
					summary: fill("The change follows the practice. ", stored.summary),
					observations,
				}),
			changeTarget,
			session,
		);
		assert.equal(session.calls, 1);
		assert.deepEqual(session.rejections, []);
		const parsed = answer.parse(result.value);
		assert.ok(parsed.kind === "check" && parsed.judgment.outcome === stored.outcome);
		assert.ok(!("question" in parsed.judgment) && !("settledBy" in parsed.judgment));
		assert.ok("evidence" in parsed.judgment);
		assert.deepEqual(
			parsed.judgment.evidence.map((claim) => claim.quotes[0].source),
			stored.observations.map((o) => `source-${o.page}`),
		);
	}
});
void test("a decision keeps the observation with an exact quote and never the one with a quote on no page", async () => {
	const exact = fill("The second file documents the excluded case. ", 43).trimEnd();
	const invented = fill("No page holds this sentence ", 27);
	const pages = pagesWith(2, { 2: exact });
	const session = conversation();
	const first = {
		page: 1,
		quote: invented,
		statement: fill("The first file is out of scope. ", 90),
	};
	const second = {
		page: 2,
		quote: exact,
		statement: fill("The second file is out of scope. ", 96),
	};
	const result = await investigate(
		{ ...options, tools: false },
		[{ ...change, pages }],
		async () => assert.fail("unexpected read"),
		async (_messages, index) =>
			say({
				observations: [index === 0 ? { ...first, severity: "MINOR" } : first, second],
				outcome: "DOES_NOT_APPLY",
				summary: fill("The practice does not apply to this change. ", 140),
			}),
		changeTarget,
		session,
	);
	assert.equal(session.calls, 2);
	assert.deepEqual(session.rejections, [
		{ attempt: 1, reason: "BAD_QUOTE", field: "observations.0.quote" },
		{ attempt: 2, reason: "BAD_QUOTE", field: "observations.0.quote" },
	]);
	assert.ok(!JSON.stringify(result.value).includes(invented));
	const parsed = answer.parse(result.value);
	assert.ok(parsed.kind === "check" && parsed.judgment.outcome === "DOES_NOT_APPLY");
	assert.deepEqual(parsed.judgment.evidence, [
		{
			kind: "observed",
			statement: second.statement,
			quotes: [{ source: "source-2", revision: "r", from: 1, to: 1, quote: exact }],
		},
	]);
});

void test("only the displayed attribution reaches the model in either Review prompt", async () => {
	const byline = {
		serverId: "hidden-provider",
		subject: "hidden-subject",
		teamId: "hidden-team",
		accountId: "hidden-account",
		name: "Nia",
		time: "2026-01-01T00:00:00Z",
		version: "comment-v2",
	};
	const { quote, ...evidencePage } = page;
	const attributed = { ...change, pages: [{ ...evidencePage, byline }] };
	const saved = read.parse(attributed);
	assert.deepEqual(saved.pages[0]?.byline, byline);
	assert.ok(
		!read.safeParse({ ...change, pages: [{ ...evidencePage, author: byline.accountId }] }).success,
	);
	assert.ok(
		!read.safeParse({ ...change, pages: [{ ...evidencePage, byline: { ...byline, time: "bad" } }] })
			.success,
	);
	for (const short of [true, false]) {
		await investigate(
			{ ...options, tools: short ? false : {} },
			[saved],
			async () => assert.fail(),
			async (messages) => {
				const content = messages[0]?.content ?? "";
				assert.doesNotMatch(content, /hidden-/u);
				for (const visible of [byline.name, byline.time, byline.version]) {
					assert.ok(content.includes(visible));
				}
				return say(
					short
						? {
								outcome: "MET",
								summary: "Checked.",
								observations: [{ page: 1, quote: quote.split("\n")[0], statement: "Checked." }],
							}
						: good,
				);
			},
			{ ...changeTarget, about: { kind: "account", role: "reviewer", id: byline.accountId } },
		);
	}
});
