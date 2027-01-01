import assert from "node:assert/strict";
import { test } from "node:test";
import { workflowData } from "#src/platform/runtime/schema.ts";
import reviewComments from "#src/reviews/workflows/catalog/criteria/review-comments.ts";
import type { Method, WorkflowData } from "#src/reviews/workflows/contract/checks.ts";
import type { SubjectType } from "#src/reviews/workflows/contract/items.ts";
import { publish } from "#src/reviews/workflows/graph/publish.ts";
import { standardMethod } from "#src/reviews/workflows/standard.ts";

const clear = {
	key: "clear",
	label: "Clear",
	description: "It says both.",
	interpretation: "MET",
} as const;
const unclear = {
	key: "unclear",
	label: "Unclear",
	description: "Neither.",
	interpretation: "NOT_MET",
} as const;
const asks = {
	question: "Q?",
	instructions: "Judge it.",
	basis: [{ kind: "PRACTICE", practice: "useful-comments" }],
} as const;
const about = <K extends SubjectType>(subject: K) =>
	({ ...asks, expectation: "It says both.", subject }) as const;
const criteria = [
	{ ...about("comment"), key: "clarity", form: "RUBRIC", options: [unclear, clear] },
	{ ...about("review"), key: "risk", form: "CATEGORY", options: [clear] },
	{ ...asks, key: "open", form: "MEASUREMENT", unit: "threads" },
] as const;
const data = {
	name: "Review comments",
	on: { item: "pull_request", events: ["new_version"] },
	reads: [{ partType: "comment", required: true }],
	criteria,
} as const satisfies WorkflowData;
type Own = Method<(typeof criteria)[number]>;
const accepts = (criterion: unknown) =>
	workflowData.safeParse({ ...data, criteria: [criterion] }).success;
const source = (body: string) => `export default async (kit) => {\n${body}\n}`;
const compile = (body: string, own: WorkflowData = data) =>
	publish("workflow.ts", source(body), undefined, own);
const count = `kit.check(["open"], {label:"Count", by: kit.rule(() => ({value: 1, because: "x"}))});`;
const rest = `kit.check(["risk"], {label:"Risk", by: kit.model("judge")}); ${count}`;

void test("a method answers only what its criteria declare", () => {
	const method: Own = async (kit) => {
		const comments = await kit.subjects("comment");
		const [first] = await kit.check(["clarity"], {
			label: "Read",
			subjects: comments,
			by: kit.rule(() => ({ answer: "unclear", because: "It names nothing." })),
		});
		if (first?.status === "ANSWERED") {
			first.answer satisfies "clear" | "unclear";
		}
		await kit.check(["open"], { label: "Count", by: kit.rule(() => ({ value: 1, because: "x" })) });
		const fine = () => ({ answer: "fine", because: "x" }) as const;
		// @ts-expect-error The criterion has no such option.
		const option = kit.check(["clarity"], { label: "R", by: kit.rule(fine) });
		// @ts-expect-error The Workflow declares no such criterion.
		const other = kit.check(["tone"], { label: "R", by: kit.model("judge") });
		const judge = { label: "R", subjects: comments, by: kit.model("judge") };
		// @ts-expect-error A review is no comment.
		const kind = kit.check(["risk"], judge);
		await Promise.all([option, other, kind]);
	};
	assert.equal(typeof method, "function");
});

void test("the standard method is published, and its picture is complete without a run", () => {
	const own = { ...data, criteria: [criteria[0], criteria[1]] } as const;
	const method = standardMethod(workflowData.parse(own).criteria);
	const { graph, nodes, roles } = publish("workflow.ts", method, undefined, own);
	assert.deepEqual(roles, ["judge"]);
	assert.deepEqual(nodes, ["sources", "check-clarity"]);
	assert.deepEqual(graph.inputs, ["comment"]);
	const [sources, check] = graph.sequence;
	assert.equal(sources?.kind, "sources");
	assert.ok(check?.kind === "check");
	assert.deepEqual(check.criteria, ["clarity", "risk"]);
	assert.equal(check.by, "MODEL");
	assert.equal(check.secondLook, false);
	// More criteria than one call should answer go into more calls, and none is lost.
	const many = Array.from({ length: 12 }, (_, i) => ({ ...criteria[0], key: `c-${i}` }));
	const [head, ...tail] = many;
	assert.ok(head);
	const all = { ...data, criteria: [head, ...tail] } as const;
	const large = publish("workflow.ts", standardMethod(all.criteria), undefined, all);
	assert.equal(large.graph.sequence.filter(({ kind }) => kind === "check").length, 3);
});

void test("publishing refuses a method that does not fit its criteria", () => {
	const read = `kit.check(["clarity"], {label:"Read", by: kit.model("judge")});`;
	assert.equal(compile(`${read} ${rest}`).nodes.length, 3);
	for (const [body, reason] of [
		[rest, /No step answers the criterion "clarity"/u],
		[
			`${read} ${rest} kit.check(["tone"], {label:"T", by: kit.model("judge")})`,
			/no criterion "tone"/u,
		],
		[`kit.check(keys, {label:"T", by: kit.model("judge")})`, /criteria of a check as literals/u],
		[`kit.check(["clarity", "clarity"], {label:"T", by: kit.model("judge")})`, /criterion once/u],
		[`kit.check(["open"], {label:"T", by: kit.model("judge")})`, /is a measurement/u],
		[`kit.check(["clarity"], {by: kit.model("judge")})`, /literal label/u],
		[`kit.check(["clarity"], {label:"T", by: judge})`, /who answers/u],
		[`kit.check(["clarity"], {label:"T", by: kit.model(role)})`, /role as a literal/u],
		[
			`const all = await kit.subjects("comment"); kit.check(["risk"], {label:"T", subjects: all, by: kit.model("judge")})`,
			/"risk" is about a review, not about a comment/u,
		],
		[
			`kit.check(["risk"], {label:"T", subjects: (await kit.subjects("comment")).slice(0, 1), by: kit.model("judge")})`,
			/"risk" is about a review/u,
		],
		[`const { check } = kit; check(["clarity"], {label:"T"})`, /Write kit.check/u],
		[`const run = kit.check; run(["clarity"], {label:"T"})`, /Call the operation directly/u],
		[`kit.subjects("issue")`, /Name one of these parts/u],
		[
			`kit.check(["open"], {label:"T", combine: "WEAKEST", by: kit.rule(() => ({value: 1, because: "x"}))})`,
			/has no weakest answer/u,
		],
		[
			`kit.check(["clarity"], {label:"T", combine: "WEAKEST", by: kit.model("judge", {secondLook: true})})`,
			/needs one answer to doubt/u,
		],
	] as const) {
		assert.throws(() => compile(body), reason, body);
	}
});

void test("branches, loops and two steps for one criterion stay visible and distinct", () => {
	const { graph, nodes } = compile(
		`if (x) { await kit.check(["clarity"], {label:"A", by: kit.model("judge")}) } else { await kit.check(["clarity"], {label:"B", by: kit.model("judge", {secondLook: true})}) }\n${rest}`,
	);
	const [branch] = graph.sequence;
	assert.ok(branch?.kind === "branch");
	assert.deepEqual(nodes, ["check-clarity", "check-clarity-2", "check-risk", "check-open"]);
	const [other] = branch.otherwise ?? [];
	assert.ok(other?.kind === "check");
	assert.equal(other.secondLook, true);
});

void test("the same method name of another object is no step", () => {
	const read = `kit.check(["clarity"], {label:"Read", by: kit.model("judge")});`;
	assert.equal(compile(`schema.check(value); list.subjects(); ${read} ${rest}`).nodes.length, 3);
});

void test("the shipped criteria of Review comments fit the contract and need no code", () => {
	const shipped = workflowData.parse(reviewComments);
	const { graph } = publish("workflow.ts", standardMethod(shipped.criteria), undefined, shipped);
	assert.match(JSON.stringify(graph), /comment-clarity.*comment-tone.*risk-looked-at/u);
	// The levels of a rubric are numbered from the lowest, so their order is part of the question.
	const [first, ...others] = reviewComments.criteria;
	const turned = { ...first, options: first.options.toReversed() };
	assert.ok(!workflowData.safeParse({ ...reviewComments, criteria: [turned, ...others] }).success);
});

void test("an answer says how it stands to the expectation, and never the opposite of its name", () => {
	const option = (key: string, interpretation?: string) => ({
		key,
		label: key,
		description: "What one can see.",
		...(interpretation === undefined ? {} : { interpretation }),
	});
	const expects = (form: string, ...options: unknown[]) =>
		accepts({ ...about("comment"), key: "q", form, options });
	const informs = (form: string, ...options: unknown[]) =>
		accepts({ ...asks, key: "q", form, options });
	assert.ok(expects("DECISION", option("not_met", "NOT_MET"), option("met", "MET")));
	assert.ok(!expects("DECISION", option("no", "NOT_MET"), option("yes", "MET")));
	assert.ok(!expects("CATEGORY", option("met", "NOT_MET")));
	assert.ok(
		expects("RUBRIC", option("low", "NOT_MET"), option("mid", "MET"), option("high", "MET")),
	);
	assert.ok(!expects("RUBRIC", option("low", "MET"), option("high", "PARTLY_MET")));
	// An expectation and the interpretation of every answer come together or not at all.
	assert.ok(informs("CATEGORY", option("asked_back"), option("fixed")));
	assert.ok(!informs("CATEGORY", option("asked_back"), option("fixed", "MET")));
	assert.ok(!expects("CATEGORY", option("asked_back"), option("fixed", "MET")));
	assert.ok(!informs("DECISION", option("not_met"), option("met")));
	const open = { ...asks, key: "open", form: "MEASUREMENT", unit: "threads" };
	assert.ok(accepts(open));
	assert.ok(!accepts({ ...open, expectation: "None is open." }));
});

void test("a question names only what its kind of work has, and by whose right it asks", () => {
	const one = { ...about("comment"), key: "q", form: "CATEGORY", options: [clear] };
	const { basis, ...bare } = one;
	assert.ok(accepts({ ...one, responsible: { scope: "SUBJECT", role: "author" } }));
	assert.ok(accepts({ ...one, responsible: { scope: "ITEM", role: "merged_by" } }));
	assert.ok(!accepts({ ...one, responsible: { scope: "SUBJECT", role: "merged_by" } }));
	assert.ok(!accepts({ ...one, subject: "frame" }));
	assert.ok(!accepts(bare));
	assert.ok(accepts({ ...bare, requirement: "acceptance_criterion" }));
	assert.ok(
		accepts({
			...bare,
			basis: [...basis, { kind: "PASSAGE", item: "7", version: "3", quote: "Say why." }],
		}),
	);
	const starts = (item: string, event: string) =>
		workflowData.safeParse({ ...data, on: { item, events: [event] } }).success;
	assert.ok(starts("pull_request", "merged"));
	assert.ok(!starts("issue", "merged"));
});
