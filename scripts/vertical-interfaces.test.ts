import assert from "node:assert/strict";
import { test } from "node:test";

import { main, packageName, plan, root, type Sources } from "./verticals/plan.ts";
import { prove } from "./verticals/proof.ts";
import { externalNames } from "./verticals/references.ts";

function project(scope: string, before: Sources) {
	const move = plan(scope, before);
	assert.deepEqual(move.names.blocked, []);
	const after = new Map(move.create);
	for (const [file, source] of before) {
		const target = move.paths.get(file) ?? file;
		let result = source
			.replace(`package ${packageName(file)};`, `package ${packageName(target)};`)
			.replace(
				/^import (?<name>[\w.]+);/mu,
				(_, type: string) => `import ${move.types.get(type) ?? type};`,
			);
		for (const [from, to] of move.names.edits.get(file) ?? []) {
			result = to === "" ? result.replace(`    ${from}\n`, "") : result.replace(from, to);
		}
		after.set(target, result);
	}
	const proof = prove(before, after, move);
	assert.ok(proof.ok, proof.remainder.join("\n"));
	return after;
}

const auth = new Map([
	[
		`${main}agent/package-info.java`,
		`@ApplicationModule(allowedDependencies = {
    "core::auth-spi",
})
package ${root}.agent;
`,
	],
	[
		`${main}agent/config/Consumer.java`,
		`package ${root}.agent.config;
import ${root}.core.auth.spi.AccountDirectory;
class Consumer { AccountDirectory directory; }
`,
	],
	[`${main}core/package-info.java`, `@ApplicationModule\npackage ${root}.core;\n`],
	[
		`${main}core/auth/spi/package-info.java`,
		`@NamedInterface("auth-spi")\npackage ${root}.core.auth.spi;\n`,
	],
	...["AccountDirectory", "InstallationReplayAudit"].map(
		(name) =>
			[
				`${main}core/auth/spi/${name}.java`,
				`package ${root}.core.auth.spi;\npublic interface ${name} {}\n`,
			] as const,
	),
]);

void test("the last consumer leaves agent after the pilot splits the auth interface", () => {
	const direct = project("all", auth);
	const pilot = project("pilot", auth);
	assert.match(pilot.get(`${main}agent/package-info.java`) ?? "", /"accounts::auth-spi"/u);
	assert.ok(direct.has(`${main}aimodels/agent/config/Consumer.java`));
	assert.equal(
		direct.get(`${main}agentruns/package-info.java`),
		`@ApplicationModule(allowedDependencies = {\n})\npackage ${root}.agentruns;\n`,
	);
	assert.deepEqual(project("all", pilot), direct);
});

void test("type-level grants follow the last consumer after the pilot", () => {
	const before = new Map(auth);
	before.delete(`${main}core/auth/spi/package-info.java`);
	for (const name of ["AccountDirectory", "InstallationReplayAudit"]) {
		const file = `${main}core/auth/spi/${name}.java`;
		before.set(
			file,
			(before.get(file) ?? "").replace(
				"public interface",
				'@NamedInterface("auth-spi") public interface',
			),
		);
	}
	const direct = project("all", before);
	const pilot = project("pilot", before);
	assert.match(pilot.get(`${main}agent/package-info.java`) ?? "", /"accounts::auth-spi"/u);
	assert.doesNotMatch(direct.get(`${main}agentruns/package-info.java`) ?? "", /auth-spi/u);
	assert.deepEqual(project("all", pilot), direct);
});

void test("a remaining consumer keeps only its half of the split grant", () => {
	const before = new Map([
		...auth,
		[
			`${main}agent/Audit.java`,
			`package ${root}.agent;
import ${root}.core.auth.spi.InstallationReplayAudit;
class Audit { InstallationReplayAudit replay; }
`,
		] as const,
	]);
	const pilot = project("pilot", before);
	assert.match(
		pilot.get(`${main}agent/package-info.java`) ?? "",
		/"accounts::auth-spi",\n {4}"core::auth-spi",/u,
	);
	const replay = project("all", pilot);
	assert.deepEqual(replay, project("all", before));
	assert.equal(
		replay.get(`${main}agentruns/package-info.java`),
		`@ApplicationModule(allowedDependencies = {\n    "core::auth-spi",\n})\npackage ${root}.agentruns;\n`,
	);
	assert.deepEqual(project("all", replay), replay);
});

void test("a private half stays private when the last consumer of the original half leaves", () => {
	const before = new Map([
		...auth,
		[
			`${main}agent/config/Consumer.java`,
			`package ${root}.agent.config;
import ${root}.core.auth.spi.InstallationReplayAudit;
class Consumer { InstallationReplayAudit audit; }
`,
		] as const,
	]);
	const pilot = project("pilot", before);
	const replay = project("all", pilot);
	assert.deepEqual(replay, project("all", before));
	assert.doesNotMatch(
		replay.get(`${main}accounts/core/auth/spi/package-info.java`) ?? "",
		/NamedInterface/u,
	);
	assert.doesNotMatch(replay.get(`${main}agentruns/package-info.java`) ?? "", /auth-spi/u);
});

const consumer = `${main}integration/core/package-info.java`;
const context = `${main}workspace/context/package-info.java`;
const files = new Map([
	[consumer, '@ApplicationModule(allowedDependencies = {"workspace::context", "workspace::spi"})'],
	[`${main}workspace/package-info.java`, "@ApplicationModule"],
	[context, '@NamedInterface("context")'],
	[`${main}workspace/context/WorkspaceContext.java`, "public record WorkspaceContext() {}"],
	[`${main}workspace/spi/package-info.java`, '@NamedInterface("spi")'],
	[`${main}workspace/spi/Reader.java`, "public interface Reader {}"],
]);

void test("a retained named interface stays on the implicit module while its sibling moves", () => {
	const result = plan("all", files);
	assert.deepEqual(result.names.blocked, []);
	assert.equal(result.paths.has(context), false);
	assert.deepEqual(
		[...(result.names.edits.get(consumer) ?? [])],
		[['"workspace::spi"', '"workspaces::spi"']],
	);
	assert.equal(result.names.edits.has(context), false);
	assert.equal(result.create.size, 0);
});

void test("a stale grant must still stop the move", () => {
	const missing = new Map(files);
	missing.delete(context);
	assert.match(plan("all", missing).names.blocked.join("\n"), /workspace::context/u);
});

void test("an incoming class cannot acquire the retained package's named interface", () => {
	const other = `${main}project/Foreign.java`;
	const result = externalNames(new Map([...files, [other, "class Foreign {}"]]), {
		root,
		paths: new Map([
			[other, `${main}workspace/context/Foreign.java`],
			[`${main}workspace/package-info.java`, `${main}workspaces/package-info.java`],
		]),
		types: new Map([[`${root}.project.Foreign`, `${root}.workspace.context.Foreign`]]),
		modules: new Map([["workspace", "workspaces"]]),
		unchanged: new Set(),
	});
	assert.match(result.blocked.join("\n"), /workspace::context/u);
});
