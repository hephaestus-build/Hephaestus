import assert from "node:assert/strict";
import { test } from "node:test";

import {
	assertArchitectureInReview,
	assertCoverage,
	assertIntegrationParts,
	assertParts,
	parameterizedClasses,
	testIdentities,
} from "./verify-server-test-selection.ts";

void test("reads skipped discovery identities including parameterized cases", () => {
	assert.deepEqual(
		testIdentities(
			'<testsuite><testcase classname="Example" name="case[1]"><skipped/></testcase><testcase classname="Example" name="case[2]"><skipped/></testcase></testsuite>',
		),
		new Set(["Example#case[1]", "Example#case[2]"]),
	);
	assert.throws(() => testIdentities("<testsuite>"));
	assert.throws(() => testIdentities('<testsuite><testcase name="missing class"/></testsuite>'));
});
void test("rejects missing tests, overlapping shards, unexpected tests and empty discoveries", () => {
	const inventory = new Set(["a", "b"]);
	assert.doesNotThrow(() => assertCoverage(inventory, [new Set(["a"]), new Set(["b"])], true));
	assert.throws(() => assertCoverage(inventory, [new Set(["a"])], true));
	assert.throws(() => assertCoverage(inventory, [inventory, new Set(["b"])], true));
	assert.throws(() => assertCoverage(inventory, [new Set(["a", "b", "c"])], true));
	assert.throws(() => assertCoverage(new Set(), [new Set()], true));
	assert.throws(() => assertCoverage(inventory, [inventory, new Set()], true));
	assert.doesNotThrow(() => assertCoverage(inventory, [inventory, new Set(["b"])], false));
});

void test("requires every integration shard to own a non-empty, disjoint part of the tier", () => {
	const integration = new Set(["Provider#a", "Startup#b", "Application#c"]);
	const providers = new Set(["Provider#a"]);
	const runtimeAndStartup = new Set(["Startup#b"]);
	const application = new Set(["Application#c"]);
	assert.doesNotThrow(() =>
		assertCoverage(integration, [providers, runtimeAndStartup, application], true),
	);
	const empty = [providers, new Set<string>(), application];
	assert.throws(() => assertCoverage(integration, empty, true), /contains no tests/u);
	const omitted = [providers, runtimeAndStartup, providers];
	assert.throws(() => assertCoverage(integration, omitted, true), /omitted/u);
	const overlapping = [providers, runtimeAndStartup, new Set(["Application#c", "Provider#a"])];
	assert.throws(() => assertCoverage(integration, overlapping, true), /overlap/u);
});

void test("the database jobs run each class once, and never split one", () => {
	const tier = new Set(["A#one", "A$Nested#two", "B#one"]);
	assertParts(tier, [new Set(["A#one", "A$Nested#two"]), new Set(["B#one"])]);
	assert.throws(() => assertParts(tier, [new Set(["A#one"]), new Set(["B#one"])]), /omitted/u);
	assert.throws(() => assertParts(tier, [tier, new Set(["B#one"])]), /overlap/u);
	assert.throws(
		() => assertParts(tier, [new Set(["A#one"]), new Set(["A$Nested#two", "B#one"])]),
		/overlap/u,
	);
});

void test("both review parts cover architecture, and even distinct methods of a class stay together", () => {
	const review = "de.tum.cit.aet.hephaestus.architecture.Review#check";
	const tier = new Set(["A#one", "A$Nested#two", review, "B#one", "C#two"]);
	const first = new Set(["A#one", "A$Nested#two"]);
	const second = new Set([review]);
	const third = new Set(["B#one"]);
	const fourth = new Set(["C#two"]);
	assertIntegrationParts(tier, [first, second, third, fourth]);
	assert.throws(() => assertIntegrationParts(tier, [first, second, third]), /omitted/u);
	assert.throws(
		() => assertIntegrationParts(tier, [first, second, third, first.union(fourth)]),
		/overlap/u,
	);
	assert.throws(
		() =>
			assertIntegrationParts(tier, [
				new Set(["A#one"]),
				second,
				third,
				new Set(["A$Nested#two", "C#two"]),
			]),
		/overlap/u,
	);
	assert.throws(
		() => assertIntegrationParts(tier, [first, third, second, fourth]),
		/Review#check/u,
	);
});

void test("a complete partition still fails when a runtime architecture check misses review", () => {
	const check = "de.tum.cit.aet.hephaestus.architecture.ExampleTest#assertContract";
	const other = "de.tum.cit.aet.hephaestus.other.ExampleTest#assertContract";
	const integration = new Set([check, other]);
	const review = new Set([other]);
	assertCoverage(integration, [review, new Set([check])], true);
	assert.throws(
		() => assertArchitectureInReview(integration, review),
		/ExampleTest#assertContract/u,
	);
	assertArchitectureInReview(integration, new Set([check]));
});

void test("rejects executed tests as inventory evidence", () => {
	for (const outcome of ["", '<failure message="Failed assertion"/>']) {
		assert.throws(() =>
			testIdentities(
				`<testsuite><testcase classname="Example" name="executed">${outcome}</testcase></testsuite>`,
			),
		);
	}
});

void test("counts a parameterized class, which a dry run does not expand, as one test", () => {
	const annotated = '@ParameterizedClass\n@ValueSource(strings = {"a", "b"})\n';
	const classes = parameterizedClasses([
		{ path: "a/TopTest.java", text: `package a;\n\n@Tag("unit")\n${annotated}class TopTest {}\n` },
		{
			path: "a/OuterTest.java",
			text: `class OuterTest {\n\t@Nested ${annotated}class Inner {}\n}\n`,
		},
		{
			path: "a/PlainTest.java",
			text: "/** Not a\n * @ParameterizedClass. */\nclass PlainTest {}\n",
		},
		{ path: "a/SameTest.java", text: `${annotated}class SameTest {}\n` },
		{ path: "b/SameTest.java", text: `${annotated}class SameTest {}\n` },
		{ path: "a/b/DeepTest.java", text: `${annotated}class DeepTest {}\n` },
		{
			path: "b/OtherTest.java",
			text: "class OtherTest {\n\t@Nested\n\t@ParameterizedClass\n\tclass TopTest {}\n}\n",
		},
	]);
	const entry = (className: string, name: string, outcome = "") =>
		testIdentities(
			`<testsuite><testcase classname="${className}" name="${name}">${outcome}</testcase></testsuite>`,
			classes,
		);
	const task = "Gradle Test Run :application:testInventory";

	// Each inventory is its own Gradle task, and all of them must give one identity.
	assert.deepEqual(entry(task, "TopTest"), new Set(["a.TopTest"]));
	assert.deepEqual(
		entry("Gradle Test Run :application:unitInventory", "TopTest"),
		new Set(["a.TopTest"]),
	);
	assert.deepEqual(entry("a.OuterTest", "Inner"), new Set(["a.OuterTest$Inner"]));

	assert.throws(() => entry("a.OtherTest", "Inner"), /executed test/u);
	assert.throws(() => entry("a.TopTest", "method()"), /executed test/u);
	assert.throws(() => entry(task, "PlainTest"), /executed test/u);
	assert.throws(() => entry(task, "SameTest"), /a\.SameTest, b\.SameTest/u);
	assert.deepEqual(entry(task, "DeepTest"), new Set(["a.b.DeepTest"]));
	// No source declares a class that inherits the annotation. Only its own entry shows that it exists.
	for (const [className, name] of [
		[task, "TopTest"],
		["a.OuterTest", "Inner"],
	] as const) {
		const twice = `<testcase classname="${className}" name="${name}"/>`.repeat(2);
		assert.throws(
			() => testIdentities(`<testsuite>${twice}</testsuite>`, classes),
			/two parameterized classes/u,
		);
	}
	assert.deepEqual(entry("b.OtherTest", "TopTest"), new Set(["b.OtherTest$TopTest"]));
	assert.throws(() => entry(task, "TopTest", "<failure/>"), /failed test/u);
});
