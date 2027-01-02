import assert from "node:assert/strict";
import { test } from "node:test";
import { checkStep } from "#src/platform/runtime/schema.ts";
import { Checking, type Step, type ToldBy, type Work } from "#src/reviews/runs/checking.ts";
import { bundles, type Asked, type CheckForm } from "#src/reviews/runs/checks.ts";
import { selectPages } from "#src/reviews/runs/investigate.ts";
import { checksOf } from "#src/reviews/workflows/author-checks.ts";
import type { Assigned } from "#src/reviews/workflows/contract/checks.ts";
import type { PinnedRead, Query } from "#src/reviews/workflows/contract/review.ts";

const pin = {
	work: "work",
	revision: "revision",
	asOf: "2026-01-01T00:00:00Z",
	manifest: { id: "m", digest: "m" },
};
const basis = {
	kind: "PRACTICE",
	name: "Comments",
	text: "A comment says what to change and why.",
} as const;
const clarity: Assigned = {
	key: "comment-clarity",
	version: "1",
	question: "Does it say what to change and why?",
	expectation: "The comment says what to change or what is wrong.",
	appliesWhen: "it asks for something",
	subject: "comment",
	instructions: "Judge the comment.",
	responsible: { scope: "SUBJECT", role: "author" },
	form: "RUBRIC",
	basis: [basis],
	options: [
		{
			key: "unclear",
			label: "Unclear",
			description: "It says neither.",
			interpretation: "NOT_MET",
		},
		{
			key: "partly",
			label: "Partly clear",
			description: "It says one of them.",
			interpretation: "PARTLY_MET",
		},
		{ key: "clear", label: "Clear", description: "It says both.", interpretation: "MET" },
	],
};
const open: Assigned = {
	key: "open-threads",
	version: "2",
	question: "How many threads were open?",
	responsible: { scope: "ITEM", role: "merged_by" },
	form: "MEASUREMENT",
	unit: "threads",
	instructions: "Count the threads without a resolution.",
	basis: [basis],
};
const bodies: Record<string, string> = {
	"review:1": "Throws on an empty list, return early.",
	"review:2": "Fix this.",
	"review:3": "Thanks!",
};
const work: Work = {
	item: pin.work,
	revision: pin.revision,
	reads: [{ partType: "comment", required: true }],
	criteria: [clarity, open],
	earlier: [],
};
const described = {
	kind: "pull",
	common: "pull_request",
	instructions: "",
	filterHelp: "",
	partTypes: { text: "The text" },
	relations: {},
};
function reply(q: Query, complete: boolean, refused?: "withheld" | "unavailable"): PinnedRead {
	const id = JSON.stringify(q);
	const members = Object.keys(bodies);
	const scope = ("partType" in q ? q.partType : undefined) ?? "items";
	const base = { id, pin, scope, query: q, scanned: 3, matches: 3 };
	const receipt = complete
		? { ...base, total: 3, status: "complete" as const, omitted: [] as const }
		: {
				...base,
				total: null,
				status: "partial" as const,
				omitted: [{ reason: "INCOMPLETE" as const }] as const,
			};
	if (refused) {
		return {
			receipt: {
				...base,
				total: null,
				status: refused,
				omitted: [{ reason: refused === "withheld" ? "WITHHELD" : "UNAVAILABLE" }],
			},
			pages: [],
			result: { state: "gap", reason: refused === "withheld" ? "refused" : "unavailable" },
		};
	}
	const address = {
		item: pin.work,
		kind: "pull",
		common: "",
		instructions: "",
		filterHelp: "",
		partTypes: {},
		relations: {},
		partType: scope,
	};
	if (q.op === "search") {
		// Without the version of the part, the tools refuse to list it.
		assert.equal(q.version, "v");
		const items = members.map((member) => ({
			...address,
			partKey: member,
			version: `v-${member}`,
		}));
		return { receipt, pages: [], result: { state: "candidates", items } };
	}
	const pages = members.map((member) => ({
		id: `${id}.${member}`,
		receipt: id,
		path: member,
		partType: scope,
		partKey: member,
		version: "v",
		source: `part:${member}`,
		revision: "v",
		from: 1,
		to: 1,
		text: bodies[member] ?? "",
		plain: bodies[member] ?? "",
		writer: { serverId: "1", subject: "7", time: "2026-01-01T08:00:00Z" },
		fields: { byAuthor: "false" },
		about: {
			part: { partType: "changed_file", partKey: "src/import.ts" },
			location: { side: "NEW" as const, startLine: 11, endLine: 11 },
		},
	}));
	return {
		receipt,
		pages,
		result: { state: "opened", ...address, version: "v", evidence: "", content: [] },
	};
}
function world(
	said: (form: CheckForm, where: string[]) => unknown,
	complete = true,
	more: Partial<Work> = {},
	refused?: "withheld" | "unavailable",
) {
	const receipts: PinnedRead["receipt"][] = [];
	const asked: { where: string[]; form: CheckForm }[] = [];
	const progress: number[][] = [];
	const checking = new Checking(
		{ ...work, ...more },
		{
			read: async (q) => {
				const read = reply(q, complete, refused);
				receipts.push(read.receipt);
				return read;
			},
			receipts: () => receipts,
			ask: async (where, { form }) => {
				asked.push({ where, form });
				const { value, faults } = form.parse(said(form, where));
				assert.ok(value, JSON.stringify(faults));
				return { said: value, call: where.join("/") };
			},
		},
	);
	const check = async (one: Step) =>
		checking.check(one, async ({ expected, finished, failed }) => {
			progress.push([expected, finished, failed]);
		});
	return { checking, check, asked, progress };
}
const step = (criteria: string[], by: Step["by"]): Step => ({
	node: "check",
	where: ["check", "1"],
	criteria,
	evidence: [],
	excluded: [],
	by,
});
const judge = { by: "MODEL", role: "judge" } as const;
const twice = { ...judge, secondLook: true } as const;
const on = (page: number, quote: string) => ({ page, quote });
const clear = {
	subject: 1,
	question: "comment-clarity",
	applies: true,
	option: "clear",
	quotes: [on(1, "return early")],
};
const thanks = {
	subject: 3,
	question: "comment-clarity",
	applies: false,
	because: "It asks for nothing.",
};
const fix = {
	n: 1,
	kind: "NEGATIVE",
	subject: 2,
	statement: "The comment does not say what to fix.",
	why: "The author has to ask first.",
	severity: "MINOR",
	quotes: [{ page: 2, quote: "Fix this." }],
};
const unclear = {
	subject: 2,
	question: "comment-clarity",
	applies: true,
	option: "unclear",
	because: "It names no change and no reason.",
	quotes: [on(2, "Fix this.")],
	findings: [1],
};
const look = (where: string[]) => where.at(-1);

void test("each comment gets its own answer, and it stands only when a second look gives it too", async () => {
	const { checking, check, asked, progress } = world((_, where) =>
		look(where) === "first"
			? { answers: [clear, unclear, thanks], findings: [fix] }
			: { answers: [clear, { ...unclear, findings: [] }, thanks], findings: [] },
	);
	const answers = await check(step(["comment-clarity"], twice));
	assert.deepEqual(
		answers.map(({ status, answer }) => [status, answer]),
		[
			["ANSWERED", "clear"],
			["ANSWERED", "unclear"],
			["NOT_APPLICABLE", undefined],
		],
	);
	// The questions ask who wrote a comment and what it points at. The account itself stays here.
	const first = asked[0]?.form.content ?? "";
	assert.ok(
		first.includes(
			'{"time":"2026-01-01T08:00:00Z","byAuthor":"false","about":{"partType":"changed_file","partKey":"src/import.ts","side":"NEW","startLine":11,"endLine":11}}',
		),
	);
	assert.doesNotMatch(first, /"subject":"7"/u);
	// The second look gets every answer, whatever it says, and no Finding.
	assert.equal(asked.length, 2);
	const again = asked[1]?.form.content ?? "";
	assert.match(
		again,
		/Answers in doubt[\s\S]*: Clear\.[\s\S]*It names no change[\s\S]*Does not apply/u,
	);
	assert.doesNotMatch(again, /does not say what to fix/u);
	const { scopes, checks, findings } = checking.result(undefined);
	const [scope, never] = scopes;
	assert.deepEqual(scope, {
		criterion: "comment-clarity",
		complete: true,
		notChecked: [],
	});
	assert.deepEqual([never?.complete, never?.notChecked], [false, [{ reason: "NO_RESULT" }]]);
	assert.deepEqual(progress.at(-1), [3, 3, 0]);
	const refuted = checks[1];
	assert.ok(refuted);
	assert.deepEqual(
		refuted.outputs.map(({ answer }) => answer),
		["unclear", "unclear"],
	);
	assert.deepEqual(refuted.findings, [1]);
	assert.deepEqual(findings[0]?.quotes, [
		{ source: "part:review:2", revision: "v", from: 1, to: 1, quote: "Fix this." },
	]);
	// A good answer needs no words of the model: those of the option explain it.
	assert.equal(checks[0]?.explanation, undefined);
});

void test("two looks that disagree leave both outputs and no answer, and the Finding goes", async () => {
	const { checking, check } = world((_, where) =>
		look(where) === "first"
			? { answers: [clear, unclear, thanks], findings: [fix] }
			: {
					answers: [
						clear,
						{ ...unclear, option: "partly" },
						{ ...clear, subject: 3, quotes: [on(3, "Thanks!")] },
					],
					findings: [],
				},
	);
	await check(step(["comment-clarity"], twice));
	const { checks, findings } = checking.result(undefined);
	const changed = checks[1];
	assert.ok(changed?.status === "INCONCLUSIVE");
	assert.equal(changed.reason, "EVALUATORS_DISAGREE");
	assert.match(changed.explanation ?? "", /“Unclear” and “Partly clear”/u);
	assert.deepEqual(
		changed.outputs.map(({ answer }) => answer),
		["unclear", "partly"],
	);
	assert.deepEqual(findings, []);
	// A good answer is doubted in the same way, and so is one that does not apply.
	assert.equal(checks[0]?.status, "ANSWERED");
	assert.equal(checks[2]?.status, "INCONCLUSIVE");
});

void test("an answer is refused when it is forgotten, given twice, undeclared or without its evidence", async () => {
	let form: CheckForm | undefined;
	const { checking, check } = world((asked) => {
		form ??= asked;
		return { answers: [clear], findings: [] };
	});
	await check(step(["comment-clarity"], judge));
	const faults = (raw: unknown) =>
		form?.parse(raw).faults.map(({ field, reason }) => [field, reason]);
	assert.deepEqual(faults({ answers: [clear, clear, thanks], findings: [] }), [
		["answers.1", "ANSWERED_TWICE"],
		["subject 2, comment-clarity", "NOT_ANSWERED"],
	]);
	for (const [answer, findings, field] of [
		[{ ...unclear, findings: [], quotes: [] }, [], "answers.1.quotes"],
		[{ ...unclear, quotes: [], searched: [1] }, [fix], "answers.1.quotes"],
		[{ ...unclear, option: "cannot tell" }, [fix], "answers.1.option"],
		[{ ...unclear, question: "tone" }, [fix], "answers.1.question"],
		[unclear, [{ ...fix, quotes: [{ page: 2, quote: "Fix that." }] }], "findings.0.quotes.0"],
		[unclear, [{ ...fix, severity: undefined }], "findings.0.severity"],
		[unclear, [{ ...fix, quotes: [], searched: [1] }], "findings.0.quotes"],
	] as const) {
		const found = faults({ answers: [clear, answer, thanks], findings });
		assert.equal(found?.[0]?.[0], field, JSON.stringify(found));
	}
	// An answer needs no Finding, whatever it says.
	assert.deepEqual(faults({ answers: [clear, { ...unclear, findings: [] }, thanks] }), []);
	// A source that proves no absence does not spoil a Finding with a good quote.
	assert.deepEqual(
		faults({ answers: [clear, unclear, thanks], findings: [{ ...fix, searched: [1] }] }),
		[],
	);
	// A remark that no answer rests on is dropped, also with a good quote. What was repaired needs its proof.
	const extra = { ...fix, n: 2, subject: 1, quotes: [{ page: 1, quote: "return early" }] };
	const complete = { answers: [clear, unclear, thanks], findings: [fix, extra] };
	assert.deepEqual(faults(complete), []);
	assert.deepEqual(
		form?.parse(complete).value?.findings.map(({ n }) => n),
		[1],
	);
	assert.equal(
		faults({ ...complete, findings: [fix, { ...extra, repaired: true, quotes: [] }] })?.length,
		1,
	);
	// What was not answered is not checked. It is no answer, and the comment stays in the count.
	const { scopes, checks } = checking.result(undefined);
	const [scope] = scopes;
	assert.ok(scope.complete);
	assert.equal(checks.length + scope.notChecked.length, 3);
	assert.deepEqual(
		scope.notChecked.map(({ subject, reason }) => [subject?.partKey, reason]),
		[
			["review:2", "INVALID_ANSWER"],
			["review:3", "INVALID_ANSWER"],
		],
	);
});

void test("a source that we may not read and one that failed each keep their reason", async () => {
	for (const [status, reason] of [
		["withheld", "WITHHELD"],
		["unavailable", "UNAVAILABLE"],
	] as const) {
		const { checking, check, asked } = world(() => ({ answers: [] }), false, {}, status);
		await check(step(["comment-clarity", "open-threads"], judge));
		assert.equal(asked.length, 0);
		// No comment is known, and the whole item needs the comments too.
		assert.deepEqual(
			checking.result(undefined).scopes.map(({ complete, notChecked }) => [complete, notChecked]),
			[
				[false, [{ reason }]],
				[true, [{ subject: { id: "item", version: "revision" }, reason }]],
			],
		);
	}
});

void test("a question that a person answered is asked again, with that answer and the places it rests on", async () => {
	const all = ["review:1", "review:2"].map((member) => ({
		id: `of-${member}`,
		criterion: "comment-clarity",
		partType: "comment" as const,
		partKey: member,
		answer: "Partly clear",
		reason: "The line says what is meant.",
		evidence: [{ item: pin.work, partType: "comment" as const, partKey: member }],
	}));
	const partly = { ...clear, option: "partly" };
	const { checking, check, asked } = world(
		() => ({ answers: [partly, { ...partly, subject: 2 }, thanks], findings: [] }),
		true,
		{ corrections: all },
	);
	await check(step(["comment-clarity"], judge));
	assert.equal(checking.result(undefined).checks.length, 3);
	const content = asked[0]?.form.content ?? "";
	assert.equal(content.match(/“Partly clear”, because: The line says/gu)?.length, 2);
	for (const { evidence } of all) {
		assert.ok(
			checking.io
				.receipts()
				.some(({ query }) => query.op === "open" && query.partKey === evidence[0]?.partKey),
		);
	}
});

const question = (id: string, key: string): Asked => ({
	subject: { id, partType: "comment", version: "v", pages: [] },
	criterion: { ...clarity, key },
});

void test("questions about one subject stay in one call, and no call has too many", () => {
	const asked = ["a", "b"].flatMap((key) => ["1", "2", "3"].map((id) => question(id, key)));
	assert.deepEqual(
		bundles(asked, 1000, 4).map((all) => all.map(({ subject }) => subject.id).join("")),
		["1122", "33"],
	);
});

void test("one call asks every question about the whole item, and takes each answer", async () => {
	const criteria = ["clear-goal", "clear-reason"].map((key): Assigned => ({
		...clarity,
		key,
		subject: undefined,
	}));
	const keys = criteria.map(({ key }) => key);
	const { check, asked } = world(
		() => ({
			answers: keys.map((key) => ({
				subject: 1,
				question: key,
				applies: true,
				missing: "The linked issue.",
			})),
			findings: [],
		}),
		true,
		{ reads: [], criteria },
	);
	const answers = await check(step(keys, judge));
	assert.equal(asked.length, 1);
	assert.match(asked[0]?.form.content ?? "", /^Questions: clear-goal, clear-reason$/mu);
	assert.deepEqual(
		answers.map(({ status }) => status),
		["INCONCLUSIVE", "INCONCLUSIVE"],
	);
});

void test("what could not be read is not checked, so the earlier answer stays, and no model is asked", async () => {
	const { checking, check, asked } = world(() => assert.fail("no model"), false);
	const [first] = await check(step(["comment-clarity"], judge));
	assert.equal(first?.status, "NOT_CHECKED");
	assert.equal(asked.length, 0);
	const { scopes, checks } = checking.result(undefined);
	assert.deepEqual(checks, []);
	assert.equal(scopes[0].complete, false);
	assert.deepEqual(
		new Set(scopes[0].notChecked.map(({ reason }) => reason)),
		new Set(["INCOMPLETE"]),
	);
});

void test("a path that is too long or cannot be read closes no other file", async () => {
	// Longer than the 512 characters of other identifiers, and exactly as many bytes as the tables hold.
	const fits = `src/${"ä".repeat(10)}${"x".repeat(1000)}`;
	assert.equal(new TextEncoder().encode(fits).length, 1024);
	const files = [fits, `${fits}ä`, "secret.bin"];
	const receipts: PinnedRead["receipt"][] = [];
	const opened: unknown[] = [];
	const checking = new Checking(
		{
			...work,
			reads: [{ partType: "changed_file", required: true }],
			criteria: [{ ...clarity, subject: "changed_file" }],
		},
		{
			read: async (q) => {
				const id = JSON.stringify(q);
				const count = q.op === "search" ? files.length : 1;
				const base = { id, pin, scope: "changed_file", query: q, scanned: count, matches: count };
				const whole = { ...base, total: count, status: "complete" as const, omitted: [] as [] };
				const about = { item: pin.work, kind: "pull", common: "", instructions: "" };
				const kind = { ...about, filterHelp: "", partTypes: {}, relations: {} };
				const address = { ...kind, partType: "changed_file" };
				if (q.op === "search") {
					receipts.push(whole);
					const items = files.map((partKey) => ({ ...address, partKey, version: "v" }));
					return { receipt: whole, pages: [], result: { state: "candidates", items } };
				}
				const member = ("partKey" in q ? q.partKey : undefined) ?? "";
				opened.push(member);
				if (member !== fits) {
					const receipt = {
						...base,
						total: null,
						status: "unavailable" as const,
						omitted: [{ reason: "UNAVAILABLE" as const }] as const,
					};
					receipts.push(receipt);
					return { receipt, pages: [], result: { state: "gap", reason: "unavailable" } };
				}
				receipts.push(whole);
				const line = { source: id, revision: "v", from: 1, to: 1, text: "x();", plain: "x();" };
				return {
					receipt: whole,
					pages: [
						{
							...line,
							id: "page",
							receipt: id,
							path: member,
							partType: "changed_file",
							partKey: member,
							version: "v",
						},
					],
					result: {
						state: "opened",
						...address,
						partKey: member,
						version: "v",
						evidence: "",
						content: [],
					},
				};
			},
			receipts: () => receipts,
			ask: async (where, { form }) => {
				const { value } = form.parse({
					answers: [{ ...clear, quotes: [on(1, "x();")] }],
					findings: [],
				});
				assert.ok(value);
				return { said: value, call: where.join("/") };
			},
		},
	);
	await checking.check(step(["comment-clarity"], judge), async () => {
		await Promise.resolve();
	});
	const { scopes, checks } = checking.result(undefined);
	assert.deepEqual(
		checks.map(({ subject, status }) => [subject.partKey, status]),
		[[fits, "ANSWERED"]],
	);
	assert.deepEqual(opened, [fits, "secret.bin"]);
	assert.equal(scopes[0].complete, false);
	assert.deepEqual(
		scopes[0].notChecked.map(({ subject, reason }) => [subject?.partKey, reason]),
		[
			["secret.bin", "UNAVAILABLE"],
			[undefined, "RESOURCE_LIMIT"],
		],
	);
	const said = { criteria: ["comment-clarity"], excluded: [], by: { by: "MODEL", role: "judge" } };
	assert.ok(checkStep.safeParse({ ...said, subjects: [`changed_file/${fits}`] }).success);
});

void test("a comment that a method leaves out is named as not selected", async () => {
	const { checking, check } = world(() => ({ answers: [clear], findings: [] }));
	await check({ ...step(["comment-clarity"], judge), subjects: ["comment/review:1"] });
	assert.deepEqual(
		checking
			.result(undefined)
			.scopes[0].notChecked.map(({ subject, reason }) => [subject?.partKey, reason]),
		[
			["review:2", "NOT_SELECTED"],
			["review:3", "NOT_SELECTED"],
		],
	);
});

const rule = (one: ToldBy) => ({ by: "RULE", told: [one] }) as const;

void test("a rule measures without a model, and cannot answer outside the criterion", async () => {
	const whole = JSON.stringify({ op: "open", item: pin.work, partType: "comment" });
	const told = {
		subject: "item",
		criterion: "open-threads",
		because: "Counted.",
		searched: [whole],
	};
	const { checking, check } = world(() => assert.fail("no model"));
	await checking.subjects("comment", []);
	const [value] = await check(step(["open-threads"], rule({ ...told, value: 1 })));
	assert.equal(value?.value, 1);
	const [counted] = checking.result(undefined).checks;
	assert.deepEqual(
		counted?.searched.map(({ id }) => id),
		[whole],
	);
	assert.deepEqual(counted.findings, []);
	const other = world(() => assert.fail("no model"));
	await other.checking.subjects("comment", []);
	await assert.rejects(
		other.check(step(["open-threads"], rule({ ...told, answer: "few" }))),
		/WORKFLOW_FAILED/u,
	);
	const comment = {
		...told,
		criterion: "comment-clarity",
		answer: "unclear",
		subject: "comment/review:2",
		searched: [],
	};
	await assert.rejects(other.check(step(["comment-clarity"], rule(comment))), /UNPROVEN_ABSENCE/u);
	// A search that found the words proves nothing about what is missing.
	const hit = {
		op: "search",
		item: pin.work,
		part: "discussion",
		text: "why",
		version: "v",
	} as const;
	await other.checking.io.read(hit, []);
	const missing = { ...told, value: 0, searched: [JSON.stringify(hit)] };
	await assert.rejects(other.check(step(["open-threads"], rule(missing))), /UNPROVEN_ABSENCE/u);
	await assert.rejects(other.check(step(["tone"], judge)), /WORKFLOW_FAILED/u);
});

void test("two steps cannot answer the same question about the same subject", async () => {
	const { check } = world(() => ({
		answers: [clear, { ...clear, subject: 2 }, thanks],
		findings: [],
	}));
	await check(step(["comment-clarity"], judge));
	await assert.rejects(check(step(["comment-clarity"], judge)), /DUPLICATE_RESULT/u);
});

const decision: Assigned = {
	key: "input-safe",
	version: "3",
	question: "Is input from outside made safe?",
	expectation: "It is made safe for the place that it reaches.",
	appliesWhen: "the change takes input from outside",
	instructions: "Judge the change.",
	form: "RUBRIC",
	basis: [basis],
	options: [
		{ key: "raw", label: "Raw", description: "It is used as it came.", interpretation: "NOT_MET" },
		{ key: "safe", label: "Safe", description: "It is made safe.", interpretation: "MET" },
	],
};
/** One file for each call, because both together are larger than what a call shows. */
function large(): PinnedRead {
	const read = reply({ op: "open", item: pin.work, partType: "comment" }, true);
	const [page] = read.pages;
	assert.ok(page);
	const pages = ["a.ts", "b.ts"].map((file) => {
		const text = [
			`start of ${file}`,
			...Array.from({ length: 600 }, () => "x".repeat(100)),
			`end of ${file}`,
		];
		return {
			...page,
			id: file,
			path: file,
			source: file,
			to: text.length,
			text: text.join("\n"),
			plain: "",
		};
	});
	return { receipt: { ...read.receipt, matches: 2 }, pages, result: read.result };
}
const safe = (option: string, quote: string) => ({
	subject: 1,
	question: "input-safe",
	applies: true,
	option,
	quotes: [{ page: 1, quote }],
});
const none = { subject: 1, question: "input-safe", applies: false, because: "It takes no input." };

const first = (where: string[]) => look(where) === "piece-1";
const askLarge = async (combine: Step["combine"], said: Parameters<typeof world>[0]) => {
	const own = world(said, true, { criteria: [decision], reads: [] });
	await own.check({
		...step(["input-safe"], judge),
		evidence: [large()],
		...(combine ? { combine } : {}),
	});
	const { checks, scopes } = own.checking.result(undefined);
	assert.equal(checks.length, 1);
	assert.deepEqual(scopes[0].notChecked, []);
	return { one: checks[0], asked: own.asked };
};

void test("a question about a large change gets one answer, the weakest or one from a last step", async () => {
	const weak = await askLarge("WEAKEST", (_, where) => ({
		answers: [first(where) ? safe("safe", "end of a.ts") : safe("raw", "end of b.ts")],
	}));
	assert.ok(weak.one?.status === "ANSWERED" && "answer" in weak.one);
	assert.equal(weak.one.answer, "raw");
	assert.deepEqual(
		weak.one.quotes.map(({ source }) => source),
		["b.ts"],
	);
	assert.equal(weak.one.outputs.length, 2);
	// A piece without input settles nothing and takes nothing away.
	const other = await askLarge("WEAKEST", (_, where) => ({
		answers: [first(where) ? none : safe("safe", "end of b.ts")],
	}));
	assert.ok(other.one && "answer" in other.one);
	assert.equal(other.one.answer, "safe");

	const last = await askLarge(undefined, (_, where) => {
		const raw = safe("raw", "end of b.ts");
		const because = "It goes into the query.";
		const given = look(where) === "last" ? { ...raw, because } : raw;
		return { answers: [first(where) ? none : given] };
	});
	assert.ok(last.one && "answer" in last.one);
	assert.equal(last.one.answer, "raw");
	assert.equal(last.asked.length, 3);
	const content = last.asked.at(-1)?.form.content ?? "";
	assert.match(content, /Piece 1:\n- subject 1, input-safe: Does not apply/u);
	assert.match(content, /end of b\.ts/u);
	assert.doesNotMatch(content, /start of b\.ts/u);
});

const about = (page: number, quote: string, option: string) => ({
	subject: 1,
	question: "covered",
	requirement: { page, quote },
	applies: true,
	option,
	quotes: [{ page, quote }],
});

async function alone(one: Assigned, more: Partial<Step>, said: Parameters<typeof world>[0]) {
	const own = world(said, true, { criteria: [one], reads: [] });
	await own.check({ ...step([one.key], judge), ...more });
	return own;
}

void test("a model names a source as read only when this request or its pieces showed all of it", async () => {
	const absent = { ...safe("raw", ""), quotes: [], searched: [1] };
	// Each comment is judged in one call, so the change beside it stays away, with a line that answers the question.
	const comments = { ...decision, subject: "comment" } as const;
	const beside = await alone(comments, { evidence: [large()] }, () => ({
		answers: [1, 2, 3].map((subject) => ({ ...safe("raw", bodies["review:1"] ?? ""), subject })),
	}));
	const [only] = beside.asked;
	assert.ok(only);
	assert.doesNotMatch(only.form.content, /\[source 1\]|end of b\.ts/u);
	assert.equal(only.form.parse({ answers: [absent] }).faults[0]?.field, "answers.0.quotes");
	// A selected line is not the source.
	const [whole] = large().pages;
	assert.ok(whole);
	const line = { ...whole, to: 1, text: "start of a.ts" };
	for (const evidence of [
		{ ...large(), pages: [whole] },
		{ ...large(), pages: [line, line], cut: true },
	]) {
		const { asked } = await alone(decision, { evidence: [evidence] }, () => ({
			answers: [safe("raw", "start of a.ts")],
		}));
		assert.doesNotMatch(asked[0]?.form.content ?? "", /\[source/u);
	}
	// Each page was in one of the pieces, and the last step knows what each of them said.
	const pieces = await alone(decision, { evidence: [large()] }, (_, where) => ({
		answers: [look(where) === "last" ? absent : none],
	}));
	assert.deepEqual(
		pieces.checking.result(undefined).checks.map(({ searched }) => searched.length),
		[1],
	);
	// A short source stands whole in one piece, yet only the last step sees the others beside it.
	const short = {
		...large(),
		pages: [
			{ ...whole, id: "c.ts", path: "c.ts", source: "c.ts", to: 1, text: "only line of c.ts" },
		],
	};
	short.receipt = { ...short.receipt, id: "short", matches: 1 };
	const mixed = await alone(decision, { evidence: [large(), short] }, () => ({ answers: [none] }));
	const [last, ...earlier] = mixed.asked.map(({ form }) => form.content).toReversed();
	assert.ok(earlier.some((content) => content.includes("only line of c.ts")));
	assert.ok(earlier.every((content) => !content.includes("[source")));
	assert.match(last ?? "", /\[source 2\]/u);
});

function searchOf(items: number, cursor?: string, next?: string): PinnedRead {
	const query = { op: "search", item: pin.work, part: "discussion", text: "why", cursor } as const;
	const read = reply({ ...query, text: "", version: "v" }, next === undefined);
	assert.ok(read.result.state === "candidates");
	const said = { query, matches: items };
	return {
		pages: [],
		result: { ...read.result, items: read.result.items.slice(0, items) },
		receipt:
			read.receipt.status === "complete"
				? { ...read.receipt, ...said }
				: { ...read.receipt, ...said, ...(next === undefined ? {} : { cursor: next }) },
	};
}

void test("a search proves an absence only when it found nothing, and what it found can be opened", async () => {
	const { asked, check } = world(() => ({ answers: [none] }), true, {
		criteria: [decision],
		reads: [],
	});
	await check(step([decision.key], judge));
	const form = asked[0]?.form;
	assert.ok(form);
	assert.match(form.show(searchOf(1)), /^### items, not all[\s\S]*"partKey":"review:1"/u);
	// The end of a list proves something only after its start.
	assert.doesNotMatch(form.show(searchOf(0, "2")), /\[source/u);
	assert.doesNotMatch(form.show(searchOf(0, undefined, "2")), /\[source/u);
	assert.match(form.show(searchOf(0, "2")), /^### \[source 1\] items, read to its end/u);
});

void test("a question about requirements is answered once for each one that the work states", async () => {
	const met: Assigned = { ...decision, key: "covered", requirement: "acceptance_criterion" };
	const all = reply({ op: "open", item: pin.work, partType: "comment" }, true);
	let form: CheckForm | undefined;
	const { checking, check } = world(
		(asked) => {
			form = asked;
			return { answers: [about(1, "return early", "safe"), about(2, "Fix this.", "raw")] };
		},
		true,
		{ criteria: [met], reads: [] },
	);
	const seen = await check({ ...step(["covered"], judge), evidence: [all] });
	assert.deepEqual(
		seen.map(({ requirement, answer }) => [requirement, answer]),
		[
			["return early", "safe"],
			["Fix this.", "raw"],
		],
	);
	assert.deepEqual(
		checking.result(undefined).checks.map(({ requirement }) => requirement?.source),
		["part:review:1", "part:review:2"],
	);
	const faults = (...answers: unknown[]) =>
		form?.parse({ answers }).faults.map(({ field }) => field);
	const { requirement, ...without } = about(1, "return early", "safe");
	assert.deepEqual(faults(without)?.[0], "answers.0.requirement");
	assert.deepEqual(
		faults({ ...without, requirement: { ...requirement, quote: "never said" } })?.[0],
		"answers.0.requirement",
	);
	assert.deepEqual(faults(about(1, "return early", "safe"), about(1, "return early", "raw")), [
		"answers.1",
	]);
	assert.deepEqual(
		faults({ subject: 1, question: "covered", applies: false, because: "None." }),
		[],
	);

	// The live model filled in the field for a question that is about no requirement, and left out its quotes.
	assert.match(JSON.stringify(form?.parameters), /"requirement"/u);
	const other = world(
		(asked) => {
			form = asked;
			const { quotes: _, ...given } = about(1, "return early", "safe");
			return { answers: [{ ...given, question: decision.key }] };
		},
		true,
		{ criteria: [decision], reads: [] },
	);
	await other.check({ ...step([decision.key], judge), evidence: [all] });
	const [one] = other.checking.result(undefined).checks;
	assert.equal(one?.requirement, undefined);
	assert.deepEqual(one && "quotes" in one && one.quotes.map(({ quote }) => quote), [
		"return early",
	]);
	assert.doesNotMatch(JSON.stringify(form?.parameters), /"requirement"/u);
});

void test("a method concludes without a question, and a withdrawn Finding is shown as withdrawn", async () => {
	const { checking, check, asked } = world(
		() => ({ answers: [clear, { ...unclear, findings: [] }, thanks] }),
		true,
		{
			earlier: [
				{
					id: "f1",
					kind: "NEGATIVE",
					withdrawn: true,
					partType: "comment",
					partKey: "review:2",
					statement: "It names no change.",
					criteria: ["comment-clarity"],
				},
			],
		},
	);
	await check(step(["comment-clarity"], judge));
	assert.match(asked[0]?.form.content ?? "", /withdrawn by a person: It names no change\./u);
	const conclusion = {
		kind: "NEGATIVE",
		severity: "MINOR",
		statement: "Two say the same.",
	} as const;
	assert.throws(() => checking.conclude(conclusion), /UNPROVEN_ABSENCE/u);
	const quotes = [{ source: "part:review:2", revision: "v", from: 1, to: 1, quote: "Fix this." }];
	assert.throws(
		() => checking.conclude({ ...conclusion, about: "comment/no", quotes }),
		/BAD_TARGET/u,
	);
	checking.conclude({ ...conclusion, about: "comment/review:2", basis: ["useful"], quotes });
	const [finding] = checking.result(undefined).findings;
	assert.deepEqual(
		[finding?.subject.partKey, finding?.state, finding?.basis],
		["review:2", "ACTIVE", ["useful"]],
	);
});

const textOf = (q: Query) => [
	{
		id: `${JSON.stringify(q)}.0`,
		receipt: JSON.stringify(q),
		path: "text",
		partType: "text",
		partKey: "text",
		version: "v7",
		source: "part:text",
		revision: "v7",
		from: 1,
		to: 1,
		text: "Every retry is counted.",
		plain: "Every retry is counted.",
	},
];

void test("the model sees the facts of the item and the text of a linked one", async () => {
	const title = "Count the retries";
	const answer = (q: Query): PinnedRead => {
		const receipt = { ...reply(q, true).receipt, matches: 0 };
		const whole = {
			...described,
			state: "opened" as const,
			item: "item" in q ? q.item : "",
			version: "v",
			evidence: "",
			content: [],
		};
		if (q.op === "follow") {
			const items = [{ ...described, item: "item:7:d" }];
			const one = { ...receipt, scanned: 1, matches: 1, total: 1 };
			return { receipt: one, pages: [], result: { state: "candidates", items, completeAt: "v" } };
		}
		if (q.op === "open" && q.partType === "text") {
			return {
				receipt: { ...receipt, matches: 1 },
				pages: textOf(q),
				result: { ...whole, partType: "text" },
			};
		}
		const facts =
			"item" in q && q.item === pin.work
				? { title: "Retry", fields: { state: "merged" } }
				: { title };
		const people = [{ role: "author", serverId: "1", subject: "56", name: "Mara" }];
		return { receipt, pages: [], result: { ...whole, ...facts, people } };
	};
	const reads: PinnedRead[] = [];
	const kit = checksOf({
		criteria: [],
		reads: [{ relation: "closes", required: false }],
		earlier: [],
		item: pin.work,
		named: async (_, run) => run(),
		call: async (_, { query }: { query?: Query }) => {
			assert.ok(query);
			const read = answer(query);
			reads.push(read);
			return read;
		},
	});
	const found = await kit.sources();
	const evidence = found.map((read) =>
		selectPages(reads, {
			receipt: read.receipt.id,
			pages: read.pages.map(({ id, from, to }) => ({ id, from, to })),
		}),
	);
	const { checking, check, asked } = world(() => ({
		answers: [{ ...clear, quotes: [], searched: [1] }, thanks],
	}));
	await check({ ...step(["comment-clarity"], judge), evidence });
	const shown = asked[0]?.form.content ?? "";
	assert.match(shown, /the item itself[^\n]*\n\nFacts: [^\n]*"title":"Retry","state":"merged"/u);
	assert.match(shown, /"people":\[\{"role":"author","name":"Mara"\}\]/u);
	assert.match(shown, /a linked item[^\n]*\n\nFacts: [^\n]*"title":"Count the retries"/u);
	assert.match(shown, /Every retry is counted\./u);
	// Without its reference, the model cannot open another part of it.
	assert.ok(shown.includes(`"item":${JSON.stringify(pin.work)},"partTypes":["text"]`));
	assert.doesNotMatch(shown, /serverId|"56"/u);
	// An answer can rest on a fact, which no line holds.
	const [answered] = checking.result(undefined).checks;
	assert.deepEqual(
		answered?.searched.map(({ query }) => query),
		[{ op: "open", item: pin.work }],
	);
});
