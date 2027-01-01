import assert from "node:assert/strict";
import { test } from "node:test";

import { publish } from "#src/graph/publish.ts";

const header = `export const meta = {name:"Check",inputs:["work"],roles:{judge:{kind:"language",required:true}}} satisfies Meta;`;
function compile(body: string) {
	return publish(
		"workflow.ts",
		`${header}\nexport default async ({agent, step, open, each}) => {\n${body}\n}`,
	);
}

void test("publishing reads both paths and a loop without running the module", () => {
	const result = compile(`if (flag) {
   for (const item of xs) await step("inspect",{label:"Inspect"},async()=>open(item));
 } else await agent("judge","", {role:"judge",label:"Judge"});
 throw new Error("Never execute this file while publishing");`);
	assert.match(result.nodes.join(","), /^inspect,open-\d+,judge$/u);
	assert.ok(result.source.includes(JSON.stringify(result.nodes[1])));
	const branch = result.graph.sequence[0];
	assert.ok(branch?.kind === "branch");
	assert.equal(branch.body[0]?.kind, "loop");
	assert.equal(branch.body[0].body[0]?.body[0]?.kind, "open");
	assert.equal(branch.otherwise?.[0]?.kind, "agent");
	assert.deepEqual(result.roles, ["judge"]);
	assert.doesNotMatch(result.source, /satisfies Meta/u);
});

void test("unknown, duplicate or dynamic effect names fail at their source location", () => {
	for (const source of [
		"open(key, {})",
		'kit.read("obsolete", {})',
		"(open)(key, {})",
		"const fetch = open; fetch(key, {})",
		"let fetch; fetch = open; fetch(key, {})",
		"kit[key](key, {})",
		"const { ['open']: fetch } = kit; open(key, {})",
		"each(prefix+i,xs,f)",
		'step("a",{},f); step("a",{},f)',
		'kit.agent(name,"",{})',
		"const { open: fetch } = kit; open(name, {})",
		"const run = kit.step; run(name,{},f)",
		'kit["step"](name,{},f)',
		'agent("a","",{role:"other"})',
	]) {
		assert.throws(() => compile(source), /workflow\.ts:3:/u, source);
	}
});

void test("helper calls keep their own scope and ordinary unrelated methods stay outside the graph", () => {
	const result = compile(
		'function load() { return kit.open(query); labels.find(x => x); }\n await each("items", xs, load); labels.get(key)',
	);
	assert.equal(result.graph.sequence[0]?.kind, "helper");
	assert.match(result.nodes.join(","), /^open-\d+,items$/u);
});

void test("reject malformed modules and executable metadata", () => {
	assert.throws(() => compile("if ("), /workflow\.ts:/u);
	assert.throws(
		() => publish("bad.ts", "export const meta = build(); export default run"),
		/bad\.ts:1:/u,
	);
	assert.throws(() => compile('return import("side-effect")'), /workflow\.ts:3:/u);
});

void test("the published module has one entry and static inputs and roles", () => {
	for (const source of [
		header,
		`${header}export default run; export default other;`,
		`${header.replace("inputs:", "...defaults, inputs:")}export default run`,
		`${header.replace("inputs:", "inputs:[], inputs:")}export default run`,
		`${header.replace("kind:", "...role, kind:")}export default run`,
		`${header.replace("judge:", "[role]:")}export default run`,
		`${header.replace("judge:", "judge: {}, judge:")}export default run`,
		`${header.replace("const meta", "let meta")}export default run`,
	]) {
		assert.throws(() => publish("bad.ts", source), /bad\.ts:1:/u, source);
	}
});
