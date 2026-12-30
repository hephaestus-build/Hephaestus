import assert from "node:assert/strict";
import { test } from "node:test";
import { WorkflowError } from "#src/channel.ts";
import type { Read, Target } from "#src/contract/review.ts";
import { conversation, investigate } from "#src/investigate.ts";
import { answer } from "#src/schema.ts";

const pin = {
	work: "work",
	revision: "revision",
	asOf: "2026-01-01T00:00:00Z",
	manifest: { id: "m", digest: "m" },
};
const query = { op: "source", scope: "record" } as const;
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
		scope: "record",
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
	tools: { maxCalls: 4, maxInputTokens: 64_000 },
};
const good = {
	kind: "checked",
	reason: "Checked.",
	evidence: [{ kind: "observed", statement: "One.", quotes: [citation] }],
};
void test("the tool exposes its fields and repairs a malformed read without dispatching it", async () => {
	const queries: unknown[] = [];
	const result = await investigate(
		options,
		[original],
		async (request) => {
			queries.push(request);
			return original;
		},
		async (messages, index, _retry, tool) => {
			const schema = tool?.tools[0]?.function.parameters;
			assert.ok(schema?.properties?.judgment !== undefined);
			assert.ok(schema.properties.kind !== undefined);
			assert.ok(schema.properties.query !== undefined);
			assert.ok(schema.properties.op !== undefined);
			if (index === 0) {
				return JSON.stringify({ read: "untrusted-value" });
			}
			if (index === 1) {
				const message = messages.at(-1)?.content ?? "";
				assert.match(message, /op.*read.*query/u);
				assert.doesNotMatch(message, /untrusted-value/u);
				return JSON.stringify({ op: "read", query });
			}
			return JSON.stringify(good);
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
		async (messages, index, _retry, tool) => {
			if (index === 0) {
				return JSON.stringify({ op: "read", query: JSON.stringify(good) });
			}
			assert.equal(tool?.tools[0]?.function.parameters.properties?.query, undefined);
			assert.match(messages.at(-1)?.content ?? "", /answer only/u);
			assert.match(messages.at(-1)?.content ?? "", /omit op and query/u);
			return JSON.stringify(good);
		},
	);
	assert.deepEqual(result.value, good);
});

void test("a second malformed read ends the step without spending another correction", async () => {
	let attempts = 0;
	await assert.rejects(
		investigate(
			options,
			[original],
			async () => assert.fail("unexpected read"),
			async () => {
				attempts += 1;
				return JSON.stringify(attempts === 1 ? { read: query } : { query });
			},
		),
		{ message: "INVALID_ANSWER" },
	);
	assert.equal(attempts, 2);
});
void test("reserve one answer after truncation without accepting partial text or starting over", async () => {
	const requests: string[] = [];
	const result = await investigate(
		options,
		[original],
		async () => assert.fail("unexpected read"),
		async (messages, index) => {
			requests.push(JSON.stringify(messages));
			if (index === 0) {
				throw new WorkflowError("ANSWER_TOO_LONG");
			}
			return JSON.stringify(good);
		},
	);
	assert.equal(requests.length, 2);
	assert.match(requests[1] ?? "", /a.ts/u);
	assert.match(requests[1] ?? "", /answer only/iu);
	assert.deepEqual(result.value, good);
});
void test("a second truncation ends the step and uncertain dispatch never gets an answer retry", async () => {
	for (const reason of ["ANSWER_TOO_LONG", "UNCERTAIN"] as const) {
		let calls = 0;
		await assert.rejects(
			investigate(
				options,
				[original],
				async () => original,
				async () => {
					calls += 1;
					throw new WorkflowError(reason);
				},
			),
			{ message: reason },
		);
		assert.equal(calls, reason === "ANSWER_TOO_LONG" ? 2 : 1);
	}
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
	const responses = [{ op: "read", query }, bad, good];
	const result = await investigate(
		options,
		[],
		async () => original,
		async (messages) => {
			prompts.push(JSON.stringify(messages));
			return JSON.stringify(responses.shift());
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
void test("a workflow check reopens the same agent and cannot reset its call allowance", async () => {
	const state = conversation();
	const prompts: string[] = [];
	const run = async (correction?: string) =>
		investigate(
			{ ...options, tools: false, correction },
			[original],
			async () => original,
			async (messages) => {
				prompts.push(JSON.stringify(messages));
				return JSON.stringify(good);
			},
			undefined,
			state,
		);
	await run();
	await run("Please check the author.");
	assert.match(prompts.at(-1) ?? "", /Checked\./u);
	assert.match(prompts.at(-1) ?? "", /check the author/u);
	await assert.rejects(run("again"), /RESOURCE_LIMIT/u);
});
void test("a read outside the allowlist and an exhausted allowance cannot reach Work", async () => {
	let reads = 0;
	let calls = 0;
	const work = async () => {
		reads += 1;
		return original;
	};
	const ask = async () => {
		calls += 1;
		return JSON.stringify({ op: "read", query });
	};
	await assert.rejects(
		investigate({ ...options, tools: { ...options.tools, allow: ["search"] } }, [], work, ask),
		/UNSUPPORTED/u,
	);
	await assert.rejects(
		investigate({ ...options, tools: { ...options.tools, maxInputTokens: 1 } }, [], work, ask),
		/RESOURCE_LIMIT/u,
	);
	assert.equal(reads, 0);
	assert.equal(calls, 1);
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
				return JSON.stringify({
					kind: "result",
					judgment: { outcome: "MET", extra: "untrusted draft" },
				});
			}
			return JSON.stringify(good);
		},
		undefined,
		session,
	);
	assert.deepEqual(result.value, good);
	assert.equal(requests.length, 2);
	assert.deepEqual(session.rejections, [
		{ attempt: 1, reason: "INVALID_ANSWER", field: "judgment.summary" },
	]);
	assert.match(requests[1] ?? "", /judgment\.summary/u);
	assert.doesNotMatch(requests[1] ?? "", /untrusted draft/u);
});
void test("judgment lengths are checked before submission and the correction names the limit", async () => {
	const summary = "a".repeat(160);
	const judgment = { outcome: "MET", summary, evidence: good.evidence };
	const valid = { kind: "result", judgment };
	const result = await investigate(
		options,
		[original],
		async () => assert.fail("unexpected read"),
		async (messages, index) => {
			if (index === 0) {
				return JSON.stringify({ ...valid, judgment: { ...judgment, summary: `${summary}x` } });
			}
			assert.match(messages.at(-1)?.content ?? "", /judgment\.summary.*160/u);
			return JSON.stringify(valid);
		},
	);
	assert.deepEqual(result.value, valid);
	const claim = { ...good.evidence[0], statement: "x".repeat(4000) };
	const accepted = (evidence: object[]) =>
		answer.safeParse({ ...valid, judgment: { ...judgment, evidence } }).success;
	assert.ok(accepted([claim, claim, { ...claim, statement: "x".repeat(1998) }]));
	assert.ok(!accepted([claim, claim, { ...claim, statement: "x".repeat(1999) }]));
	assert.ok(!accepted([{ ...claim, statement: `${claim.statement}x` }]));
	assert.ok(!accepted([{ ...claim, quotes: [{ ...citation, quote: "x".repeat(4097) }] }]));
	assert.ok(!accepted([{ ...claim, statement: "bad\0text" }]));
	assert.ok(
		!answer.safeParse({
			kind: "result",
			judgment: {
				outcome: "NOT_MET",
				summary,
				problems: [{ ...claim, statement: `${summary}x`, severity: "MAJOR" }],
			},
		}).success,
	);
});
void test("a quote from a different revision triggers one correction", async () => {
	let calls = 0;
	const result = await investigate(
		options,
		[original],
		async () => original,
		async () =>
			JSON.stringify(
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
void test("only the chosen host pages are visible to a model", async () => {
	const { selectPages } = await import("#src/investigate.ts");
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
				return JSON.stringify({ op: "read", query });
			}
			return JSON.stringify({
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
void test("schema, length and workflow corrections share one allowance", async () => {
	for (const first of ["schema", "length", "workflow"]) {
		const state = conversation();
		const run = async (correction?: string) =>
			investigate(
				{ ...options, correction },
				[original],
				async () => assert.fail("unexpected read"),
				async (_messages, index) => {
					if (first === "schema" && index === 0) {
						return "{}";
					}
					if ((first === "length" && index === 0) || (first === "workflow" && index === 1)) {
						throw new WorkflowError("ANSWER_TOO_LONG");
					}
					return JSON.stringify(good);
				},
				undefined,
				state,
			);
		await run();
		await assert.rejects(run("Check again."), {
			message: first === "workflow" ? "ANSWER_TOO_LONG" : "INVALID_ANSWER",
		});
		assert.equal(state.calls, 2);
	}
});

const changeTarget = {
	id: "t",
	practice: {
		key: "tests",
		version: "1",
		name: "Include tests",
		text: "Include new tests.",
		required: ["change"],
	},
	about: { kind: "work" },
} satisfies Target;
const change: Read = {
	...original,
	receipt: { ...original.receipt, scope: "change", query: { op: "source", scope: "change" } },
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
		async (messages, index, _retry, tool) => {
			const schema = tool?.tools[0]?.function.parameters;
			assert.ok(schema?.properties?.outcome !== undefined);
			assert.ok(schema.properties.observations !== undefined);
			assert.doesNotMatch(JSON.stringify(schema), /"query"/u);
			assert.match(messages[0]?.content ?? "", /Include new tests/u);
			if (index === 1) {
				assert.match(messages.at(-1)?.content ?? "", /BAD_QUOTE/u);
			}
			return JSON.stringify({
				outcome: "MET",
				summary: "It has a test.",
				observations: [responses[index]],
			});
		},
		changeTarget,
		session,
	);
	assert.deepEqual(result.value, {
		kind: "result",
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
		async (messages, index, _retry, tool) => {
			const schema = tool?.tools[0]?.function.parameters;
			assert.ok(schema?.properties?.outcome !== undefined);
			assert.equal(schema.properties.query, undefined);

			assert.deepEqual(schema.oneOf?.[0], {
				properties: {
					outcome: { const: "NOT_MET" },
					observations: {
						items: { required: ["severity"], properties: { statement: { maxLength: 160 } } },
					},
				},
			});
			assert.match(JSON.stringify(schema), /"TRIVIAL","MINOR","MAJOR","CRITICAL"/u);
			if (index === 1) {
				assert.match(
					messages.at(-1)?.content ?? "",
					/observations\.0\.severity.*NOT_MET.*TRIVIAL.*MINOR.*MAJOR.*CRITICAL/u,
				);
			}
			return JSON.stringify({
				outcome: "NOT_MET",
				summary: "Explain the reason.",
				observations: [index === 0 ? observation : { ...observation, severity: "MINOR" }],
			});
		},
		changeTarget,
	);
	const parsed = answer.parse(result.value);
	assert.ok(parsed.kind === "result" && parsed.judgment.outcome === "NOT_MET");
	assert.equal(parsed.judgment.problems[0].severity, "MINOR");
});

void test("a Met observation drops an extra severity without a correction on either answer format", async () => {
	for (const compact of [false, true]) {
		const session = conversation();
		const evidence = {
			kind: "observed",
			statement: "It has a test.",
			severity: "MAJOR",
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
						},
					],
				}
			: { kind: "result", judgment: { outcome: "MET", summary: "Checked.", evidence: [evidence] } };
		const result = await investigate(
			{ ...options, tools: false },
			[compact ? change : original],
			async () => assert.fail("unexpected read"),
			async () => JSON.stringify(raw),
			compact ? changeTarget : undefined,
			session,
		);
		assert.equal(session.calls, 1);
		assert.deepEqual(session.rejections, []);
		assert.ok(!JSON.stringify(result.value).includes("severity"));
	}
});
void test("a rejected decision identifies the field without changing the model answer", async () => {
	const observation = { page: 1, quote: "two", statement: "The change has a test." };
	const valid = { outcome: "MET", summary: "It has a test.", observations: [observation] };
	for (const [raw, field] of [
		[{ ...valid, observations: [{ ...observation, quote: "invented" }] }, "observations.0.quote"],
		[{ ...valid, observations: [{ ...observation, quote: "o" }] }, "observations.0.quote"],
		[{ ...valid, observations: [{ ...observation, page: 2 }] }, "observations.0.page"],
		[{ ...valid, summary: "x".repeat(161) }, "summary"],
		[{ summary: "Missing outcome", observations: [observation] }, "outcome"],
		[{ ...valid, extra: true }, "root"],
		[{ ...valid, outcome: "NOT_MET" }, "observations.0.severity"],
		[
			{
				...valid,
				outcome: "NOT_MET",
				observations: [{ ...observation, severity: "MINOR", statement: "x".repeat(161) }],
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
				async () => JSON.stringify(raw),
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

void test("a complete change and record distinguish an empty list of issues from an omitted source", async () => {
	const issues: Read = {
		receipt: {
			...original.receipt,
			id: "issues",
			scope: "issues",
			query: { op: "source", scope: "issues" },
			matches: 0,
			scanned: 0,
			total: 0,
		},
		pages: [],
	};
	const about = {
		...changeTarget,
		practice: { ...changeTarget.practice, required: ["record", "change", "issues"] },
	} satisfies Target;
	const description = {
		...original,
		pages: [{ ...page, path: "item/description.md", text: "Adjust the parser." }],
	};
	const result = await investigate(
		{ ...options, tools: false },
		[description, change, issues],
		async () => assert.fail("unexpected read"),
		async (messages, _index, _retry, model) => {
			assert.ok(model?.tools[0]?.function.parameters.properties?.observations !== undefined);
			assert.match(messages[0]?.content ?? "", /issues: complete, 0 entries/u);
			return JSON.stringify({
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
	assert.equal(answer.parse(result.value).kind, "result");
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
				index === 0 ? JSON.stringify({ kind: "result", judgment: text }) : JSON.stringify(good),
			undefined,
			session,
		);
		if (text === JSON.stringify(judgment)) {
			assert.deepEqual(result.value, { kind: "result", judgment });
			assert.equal(session.calls, 1);
		} else {
			assert.equal(session.calls, 2);
		}
	}
});
void test("a missing reference cites the verified empty search without an unrelated line", async () => {
	const receipt = {
		...original.receipt,
		id: "no-reference",
		query: { op: "search", scope: "record", mode: "issueReference", pattern: "issue reference" },
		matches: 0,
	} satisfies Read["receipt"];
	const draft = {
		outcome: "NOT_MET",
		summary: "Link the issue.",
		observations: [
			{
				missing: "issue reference",
				statement: "No issue in the title, description or branch.",
				severity: "MINOR",
			},
		],
	};
	const ask = async () => JSON.stringify(draft);
	const result = await investigate(
		{ ...options, tools: false },
		[change, { receipt, pages: [] }],
		async () => assert.fail(),
		ask,
		changeTarget,
	);
	const value = answer.parse(result.value);
	assert.ok(value.kind === "result" && value.judgment.outcome === "NOT_MET");
	assert.deepEqual(value.judgment.problems[0], {
		kind: "missing",
		expected: "issue reference",
		scope: "record",
		search: receipt,
		quotes: [],
		statement: draft.observations[0]?.statement,
		severity: "MINOR",
	});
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
			return JSON.stringify({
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
	assert.ok(accepted.kind === "result" && accepted.judgment.outcome === "MET");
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
		await investigate(
			{ ...options, tools: false },
			[change],
			async () => assert.fail(),
			async (messages, index) => {
				if (index === 1 && !first.includes("invented")) {
					assert.match(messages.at(-1)?.content ?? "", /array.*string/u);
				}
				return JSON.stringify({
					outcome: "MET",
					summary: "Checked.",
					observations: index === 0 ? first : observations,
				});
			},
			changeTarget,
			session,
		);
		assert.equal(session.calls, first === encoded ? 1 : 2);
		if (first.includes("invented")) {
			assert.equal(session.rejections[0]?.reason, "BAD_QUOTE");
		}
	}
});

void test("the single correction names the actual problem length and asks for a shorter statement", async () => {
	const session = conversation();
	await investigate(
		{ ...options, tools: false },
		[change],
		async () => assert.fail(),
		async (messages, index) => {
			if (index === 1) {
				assert.match(messages.at(-1)?.content ?? "", /observations\.0\.statement.*168.*160/u);
			}
			return JSON.stringify({
				outcome: "NOT_MET",
				summary: "Fix it.",
				observations: [
					{
						page: 1,
						quote: "two",
						severity: "MINOR",
						statement: index === 0 ? "x".repeat(168) : "Too long.",
					},
				],
			});
		},
		changeTarget,
		session,
	);
	assert.deepEqual(session.rejections, [
		{ attempt: 1, field: "observations.0.statement", reason: "TOO_LONG" },
	]);
});
