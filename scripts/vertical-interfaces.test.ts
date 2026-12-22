import assert from "node:assert/strict";
import { test } from "node:test";

import { main, packageName, plan, root, type Sources } from "./verticals/plan.ts";
import { prove } from "./verticals/proof.ts";
import { externalNames } from "./verticals/references.ts";
import { rewrite } from "./verticals/rewrite.ts";

function project(before: Sources) {
	const move = plan(before);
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
			result =
				to === ""
					? result.replace(`    ${from}\n`, "").replace(`${from}\n`, "")
					: result.replace(from, to);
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
    "core::authority-spi",
})
package ${root}.agent;
`,
	],
	[
		`${main}agent/config/Consumer.java`,
		`package ${root}.agent.config;
import ${root}.core.authority.spi.AccountGenerations;
class Consumer { AccountGenerations directory; }
`,
	],
	[`${main}core/package-info.java`, `@ApplicationModule\npackage ${root}.core;\n`],
	[
		`${main}core/authority/spi/package-info.java`,
		`@NamedInterface("authority-spi")\npackage ${root}.core.authority.spi;\n`,
	],
	...["AccountGenerations", "AuthorityGenerations"].map(
		(name) =>
			[
				`${main}core/authority/spi/${name}.java`,
				`package ${root}.core.authority.spi;\npublic interface ${name} {}\n`,
			] as const,
	),
]);

const agentruns = `${main}agentruns/package-info.java`;

void test("a grant of a split interface leaves with its last consumer", () => {
	const after = project(auth);
	assert.ok(after.has(`${main}aimodels/config/Consumer.java`));
	assert.equal(
		after.get(agentruns),
		`@ApplicationModule(allowedDependencies = {\n})\npackage ${root}.agentruns;\n`,
	);
	assert.deepEqual(project(after), after);
});

void test("type-level grants follow the last consumer of a split interface", () => {
	const before = new Map(auth);
	before.delete(`${main}core/authority/spi/package-info.java`);
	for (const name of ["AccountGenerations", "AuthorityGenerations"]) {
		const file = `${main}core/authority/spi/${name}.java`;
		before.set(
			file,
			(before.get(file) ?? "").replace(
				"public interface",
				'@NamedInterface("authority-spi") public interface',
			),
		);
	}
	const after = project(before);
	assert.doesNotMatch(after.get(agentruns) ?? "", /authority-spi/u);
	assert.deepEqual(project(after), after);
});

void test("a remaining consumer keeps only its half of the split grant", () => {
	const after = project(
		new Map([
			...auth,
			[
				`${main}agent/Audit.java`,
				`package ${root}.agent;
import ${root}.core.authority.spi.AuthorityGenerations;
class Audit { AuthorityGenerations replay; }
`,
			] as const,
		]),
	);
	assert.equal(
		after.get(agentruns),
		`@ApplicationModule(allowedDependencies = {\n    "workspaces::authority-spi",\n})\npackage ${root}.agentruns;\n`,
	);
	assert.deepEqual(project(after), after);
});

void test("a half without a consumer stays private", () => {
	const after = project(
		new Map([
			...auth,
			[
				`${main}agent/config/Consumer.java`,
				`package ${root}.agent.config;
import ${root}.core.authority.spi.AuthorityGenerations;
class Consumer { AuthorityGenerations audit; }
`,
			] as const,
		]),
	);
	assert.doesNotMatch(
		after.get(`${main}accounts/authority/spi/package-info.java`) ?? "",
		/NamedInterface/u,
	);
	assert.match(
		after.get(`${main}workspaces/authority/spi/package-info.java`) ?? "",
		/NamedInterface\("authority-spi"\)/u,
	);
	assert.doesNotMatch(after.get(agentruns) ?? "", /authority-spi/u);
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

void test("workspace context and SPI move together without merging their grants", () => {
	const result = plan(files);
	assert.deepEqual(result.names.blocked, []);
	assert.equal(result.paths.get(context), `${main}workspaces/context/package-info.java`);
	assert.deepEqual(
		[...(result.names.edits.get(consumer) ?? [])],
		[
			['"workspace::context"', '"workspaces::context"'],
			['"workspace::spi"', '"workspaces::spi"'],
		],
	);
	assert.equal(result.names.edits.has(context), false);
	assert.equal(result.create.size, 0);
});

void test("a retained named interface stays on the implicit module while its sibling moves", () => {
	const result = externalNames(files, {
		root,
		paths: new Map([
			[`${main}workspace/package-info.java`, `${main}workspaces/package-info.java`],
			[`${main}workspace/spi/package-info.java`, `${main}workspaces/spi/package-info.java`],
			[`${main}workspace/spi/Reader.java`, `${main}workspaces/spi/Reader.java`],
		]),
		types: new Map([[`${root}.workspace.spi.Reader`, `${root}.workspaces.spi.Reader`]]),
		modules: new Map([
			["workspace", "workspaces"],
			["workspace::spi", "workspaces::spi"],
		]),
		unchanged: new Set(),
	});
	assert.deepEqual(result.blocked, []);
	assert.deepEqual(
		[...(result.edits.get(consumer) ?? [])],
		[['"workspace::spi"', '"workspaces::spi"']],
	);
	assert.equal(result.edits.has(context), false);
});

void test("a stale grant must still stop the move", () => {
	const missing = new Map(files);
	missing.delete(context);
	assert.match(plan(missing).names.blocked.join("\n"), /workspace::context/u);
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

const port = (pkg: string, name: string, annotation = "") =>
	[
		`${main}connections/${pkg.replaceAll(".", "/")}/${name}.java`,
		`package ${root}.connections.${pkg};\n${annotation}public interface ${name} {}\n`,
	] as const;

/** Connections with a port, an event and a type that already has the new interface, and one module that uses them. */
function connections(granted: string, uses: readonly string[]) {
	return new Map([
		[
			`${main}work/package-info.java`,
			`@ApplicationModule(allowedDependencies = {\n${granted}})\npackage ${root}.work;\n`,
		],
		...uses.map((name, index) => {
			const simple = name.slice(name.lastIndexOf(".") + 1);
			return [
				`${main}work/Use${String(index)}.java`,
				`package ${root}.work;\nimport ${root}.connections.${name};\nclass Use${String(index)} { ${simple} port; }\n`,
			] as const;
		}),
		[`${main}connections/package-info.java`, `@ApplicationModule\npackage ${root}.connections;\n`],
		[
			`${main}connections/spi/package-info.java`,
			`@NamedInterface("spi")\npackage ${root}.connections.spi;\n`,
		],
		[
			`${main}connections/events/package-info.java`,
			`@NamedInterface("events")\npackage ${root}.connections.events;\n`,
		],
		[
			`${main}connections/handler/package-info.java`,
			`@NamedInterface("handler")\npackage ${root}.connections.handler;\n`,
		],
		port("spi", "IntegrationRef"),
		port("spi", "ConnectionStrategy"),
		port("events", "ConnectionLifecycleEvent"),
		port("handler", "IntegrationMessageHandler"),
		port("egress", "OutboundEgressGuard", '@NamedInterface(name = "api", propagate = false)\n'),
	]);
}

/** Moves with the rewrite of the tool, which also drops the description of a folder that joins another one. */
function joined(input: Sources) {
	const move = plan(input);
	assert.deepEqual(move.names.blocked, []);
	const after = rewrite(input, move);
	const proof = prove(input, after, move);
	assert.ok(proof.ok, proof.remainder.join("\n"));
	return after;
}

const grants = (after: Sources) =>
	[...(after.get(`${main}work/package-info.java`) ?? "").matchAll(/"(?<key>[\w:-]+)"/gu)].map(
		(match) => match.groups?.key,
	);

void test("two interfaces that meet in one folder take its name, and a module keeps one grant for them", () => {
	const after = joined(
		connections(
			'    "connections::api",\n    "connections::events",\n    "connections::handler",\n    "connections::spi",\n',
			[
				"spi.IntegrationRef",
				"events.ConnectionLifecycleEvent",
				"handler.IntegrationMessageHandler",
				"egress.OutboundEgressGuard",
			],
		),
	);
	assert.deepEqual(grants(after), ["connections::api", "connections::provider"]);
	for (const [folder, name] of [
		["api", "api"],
		["provider", "provider"],
	]) {
		assert.match(
			after.get(`${main}connections/${folder ?? ""}/package-info.java`) ?? "",
			new RegExp(`NamedInterface\\("${name ?? ""}"\\)`, "u"),
		);
	}
	assert.match(
		after.get(`${main}connections/egress/OutboundEgressGuard.java`) ?? "",
		/NamedInterface\(name = "api", propagate = false\)/u,
	);
	assert.deepEqual(joined(after), after);
});

void test("a module gets a grant only for the folders that it uses", () => {
	const granted = '    "connections::handler",\n    "connections::spi",\n';
	assert.deepEqual(grants(joined(connections(granted, ["spi.ConnectionStrategy"]))), [
		"connections::provider",
	]);
	assert.deepEqual(
		grants(
			joined(connections(granted, ["spi.IntegrationRef", "handler.IntegrationMessageHandler"])),
		),
		["connections::provider", "connections::api"],
	);
});
