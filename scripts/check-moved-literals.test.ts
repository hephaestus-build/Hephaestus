import assert from "node:assert/strict";
import { test } from "node:test";

import { staleLiterals } from "./check-moved-literals.ts";
import { main, root, testRoot } from "./verticals/plan.ts";

void test("the architecture guard catches stale relative test classes and repair methods", () => {
	const files = new Map([
		[
			`${testRoot}accounts/PersonalGoalIntegrationTest.java`,
			"class PersonalGoalIntegrationTest {}",
		],
		[`${main}operations/productfeedback/DestinationService.java`, "class DestinationService {}"],
		[
			`${testRoot}architecture/SpringTestContextArchitectureTest.java`,
			'assignment("account.PersonalGoalIntegrationTest", "goal")',
		],
		[
			`${testRoot}architecture/AfterCommitRepairArchTest.java`,
			'"productfeedback.DestinationService.repair"',
		],
		[`${testRoot}Fixture.java`, '"account.PersonalGoalIntegrationTest"'],
	]);
	assert.equal(staleLiterals(files).length, 2);
});

void test("a literal with no mapped destination does not break the evergreen check", () => {
	assert.deepEqual(staleLiterals(new Map([[`${testRoot}Fixture.java`, `"${root}.zzz.Foo"`]])), []);
});

void test("a query fails after a move even in a text block, a test, a formula or a native query", () => {
	const old = `${root}.workspace.Workspace`;
	const current = `${root}.workspaces.Workspace`;
	const files = new Map([
		[`${main}workspaces/Workspace.java`, "class Workspace {}"],
		[
			`${main}billing/Policy.java`,
			`@Query("""\nSELECT new ${old}(w) WHERE w.status = ${old}.WorkspaceStatus.ACTIVE\n""")`,
		],
		[`${testRoot}billing/Query.java`, `@Query(value = "select ${old}", nativeQuery = true)`],
		[`${main}workspace/Rate.java`, `@Formula("${old}.x")`],
	]);
	const failures = staleLiterals(files);
	assert.equal(failures.length, 4);
	for (const failure of failures) {
		assert.ok(failure.endsWith(`Use ${current}`));
	}
	assert.deepEqual(
		staleLiterals(new Map([...files].map(([key, value]) => [key, value.replaceAll(old, current)]))),
		[],
	);
	files.set(`${main}workspace/Workspace.java`, "class Workspace {}");
	assert.deepEqual(staleLiterals(files), []);
});
void test("a stable listener id does not excuse a stale use of the same name", () => {
	const old = `${root}.core.auth.AccountDeletionRecord`;
	const event = `${root}.core.event.AccountDeletionRequestedEvent`;
	const listener = `@ApplicationModuleListener(id = "${old}.on(${event})") void on(${event} event) {}`;
	const files = new Map([
		[
			`${main}accounts/core/auth/AccountDeletionRecord.java`,
			`class AccountDeletionRecord { ${listener}\n@Query("select new ${old}(e)") void query() {} }`,
		],
	]);
	assert.equal(staleLiterals(files).length, 1);
});
