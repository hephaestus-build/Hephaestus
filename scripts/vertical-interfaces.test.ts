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

void test("workspace context and SPI move together without merging their grants", () => {
	const result = plan("all", files);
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

const descriptor = (pkg: string) => `${main}${pkg.replaceAll(".", "/")}/package-info.java`;
const moduleInfo = (pkg: string, annotation: string) =>
	[descriptor(pkg), `${annotation}\n@NullMarked\npackage ${root}.${pkg};\n`] as const;
const closed = "@ApplicationModule(allowedDependencies = {})";
const work = new Map<string, string>([
	[
		descriptor("evidence"),
		`/** Contract */\n${closed}\n@NullMarked\npackage ${root}.evidence;\n\nimport org.springframework.modulith.ApplicationModule;\n`,
	],
	moduleInfo("evidence.capture", '@NamedInterface("capture")'),
	moduleInfo(
		"integration.slack",
		'@ApplicationModule(allowedDependencies = {"evidence", "integration.chat::item"})',
	),
	moduleInfo(
		"integration.outline",
		'@ApplicationModule(allowedDependencies = {"evidence::capture", "integration.docs::item"})',
	),
	moduleInfo("mentor", closed),
	moduleInfo("relationship", closed),
	[`${main}evidence/Fact.java`, `package ${root}.evidence;\npublic record Fact() {}\n`],
	[
		`${main}agent/conversation/Use.java`,
		`package ${root}.agent.conversation;\nimport ${root}.evidence.Fact;\nclass Use { Fact fact; }\n`,
	],
	...["chat", "docs"].flatMap((kind) => [
		moduleInfo(
			`integration.${kind}`,
			'@org.springframework.modulith.ApplicationModule(\n    allowedDependencies = {"evidence"})',
		),
		moduleInfo(`integration.${kind}.item`, '@org.springframework.modulith.NamedInterface("item")'),
	]),
]);

void test("Work exposes separate contracts and preserves only the caller's existing grants", () => {
	const before = new Map([...work, ...auth]);
	const direct = project("all", before);
	const pilot = project("pilot", before);
	for (const [file, source] of work) {
		assert.equal(pilot.get(file), source);
	}
	assert.deepEqual(project("all", pilot), direct);
	assert.deepEqual(project("all", direct), direct);
	const info = (pkg: string) => direct.get(descriptor(pkg)) ?? "";
	assert.equal(project("work", work).get(descriptor("work.evidence")), info("work.evidence"));
	assert.equal(
		info("work.evidence"),
		`/** Contract */\n@NamedInterface("evidence")\n@NullMarked\npackage ${root}.work.evidence;\n\nimport org.springframework.modulith.NamedInterface;\n`,
	);
	assert.match(info("work.evidence.capture"), /@NamedInterface\("evidence-capture"\)/u);
	for (const kind of ["chat", "docs"]) {
		const pkg = `work.integration.${kind}`;
		assert.equal(info(pkg), `@NullMarked\npackage ${root}.${pkg};\n`);
		assert.ok(info(`${pkg}.item`).includes(`NamedInterface("${kind}-item")`));
	}
	assert.match(info("integration.slack"), /\{"work::evidence", "work::chat-item"\}/u);
	assert.match(info("integration.outline"), /\{"work::evidence-capture", "work::docs-item"\}/u);
	assert.equal(info("mentor"), work.get(descriptor("mentor")));
	assert.ok(info("mentor.relationship").includes('NamedInterface("relationship")'));
});

void test("the proof rejects broader Work access, a restored child or missing metadata", () => {
	const move = plan("all", work);
	const direct = project("all", work);
	for (const [pkg, from, to] of [
		["integration.slack", "work::chat-item", "work::docs-item"],
		["integration.outline", "work::evidence-capture", "work"],
		["work.evidence", "NamedInterface", "ApplicationModule"],
		["work.evidence.capture", "evidence-capture", "evidence"],
		["work.integration.docs", "@NullMarked", "@ApplicationModule"],
		["work.integration.chat.item", "chat-item", "docs-item"],
		["mentor", "{}", '{"work::evidence"}'],
	] as const) {
		const after = new Map(direct);
		const file = descriptor(pkg);
		after.set(file, (direct.get(file) ?? "").replaceAll(from, to));
		assert.equal(prove(work, after, move).ok, false, pkg);
	}
});

void test("a recipe edit cannot authorize another Work interface", () => {
	const move = plan("all", work);
	const after = project("all", work);
	const slack = descriptor("integration.slack");
	move.names.edits.get(slack)?.set('"integration.chat::item"', '"work::docs-item"');
	after.set(slack, (after.get(slack) ?? "").replace("work::chat-item", "work::docs-item"));
	assert.equal(prove(work, after, move).ok, false);
});

void test("a grant on a retired empty root cannot become a grant on Work", () => {
	const slack = descriptor("integration.slack");
	const before = new Map(work).set(
		slack,
		(work.get(slack) ?? "").replace("integration.chat::item", "integration.chat"),
	);
	assert.match(plan("all", before).names.blocked.join("\n"), /integration\.chat/u);
});

void test("a Work interface cannot admit an unrelated package", () => {
	const before = new Map(work).set(
		descriptor("work.other"),
		`@NamedInterface("docs-item")\npackage ${root}.work.other;\n`,
	);
	assert.match(plan("all", before).names.blocked.join("\n"), /interface collision docs-item/u);
});

const children = new Map([
	...work,
	moduleInfo(
		"mentor",
		`@ApplicationModule(allowedDependencies = {
    "conversation::spi",
    "relationship",
    "core"
})`,
	),
	moduleInfo("mentor.spi", '@NamedInterface("spi")'),
	moduleInfo("conversation", closed),
	moduleInfo("conversation.spi", '@NamedInterface("spi")'),
	moduleInfo("notification", closed),
	moduleInfo("notification.reports", '@NamedInterface("reports")'),
	moduleInfo("activity", closed),
	moduleInfo("activity.spi", '@NamedInterface("spi")'),
	moduleInfo("contributors", closed),
	moduleInfo(
		"integration.submission",
		`@org.springframework.modulith.ApplicationModule(
    allowedDependencies = {
        // Keep the team item contract (ADR 0165).
        "mentor::spi",
    })`,
	),
	moduleInfo(
		"agent",
		'@ApplicationModule(allowedDependencies = {"conversation", "conversation::spi", "evidence", "evidence::capture"})',
	),
	moduleInfo(
		"operations",
		'@ApplicationModule(allowedDependencies = {"conversation", "notification::reports"})',
	),
	moduleInfo(
		"integration.outline",
		'@ApplicationModule(allowedDependencies = {"conversation::spi"})',
	),
	moduleInfo(
		"integration.scm.github",
		'@ApplicationModule(allowedDependencies = {"activity::spi"})',
	),
	[
		`${main}evidence/capture/Request.java`,
		`package ${root}.evidence.capture;\npublic record Request() {}\n`,
	] as const,
	[
		`${main}agent/context/WorkspaceContextBuilder.java`,
		`package ${root}.agent.context;
import ${root}.evidence.capture.Request;
class WorkspaceContextBuilder { Request request; }
`,
	] as const,
]);

void test("nested modules keep root and SPI grants separate in either move order", () => {
	const direct = project("all", children);
	const info = (pkg: string) => direct.get(descriptor(pkg)) ?? "";
	assert.deepEqual(project("pilot", children), children);
	assert.deepEqual(project("all", project("work", children)), direct);
	assert.deepEqual(project("all", project("mentor", children)), direct);
	assert.deepEqual(project("all", project("delivery", children)), direct);
	assert.deepEqual(project("all", direct), direct);
	for (const [pkg, name] of [
		["mentor.conversation", "conversation"],
		["mentor.conversation.spi", "conversation-spi"],
		["mentor.relationship", "relationship"],
		["delivery.notification", "notification"],
		["delivery.notification.reports", "notification-reports"],
		["work.activity", "activity"],
		["work.activity.spi", "activity-spi"],
		["work.contributors", "contributors"],
		["work.integration.submission", "submission"],
	] as const) {
		assert.ok(info(pkg).includes(`NamedInterface("${name}")`), pkg);
		assert.doesNotMatch(info(pkg), /ApplicationModule/u);
	}
	assert.match(info("mentor.spi"), /NamedInterface\("spi"\)/u);
	assert.match(info("operations"), /\{"mentor::conversation", "delivery::notification-reports"\}/u);
	assert.match(info("integration.outline"), /\{"mentor::conversation-spi"\}/u);
	assert.match(info("integration.scm.github"), /\{"work::activity-spi"\}/u);
	assert.match(
		info("agentruns"),
		/\{"mentor::conversation", "mentor::conversation-spi", "work::evidence", "work::evidence-capture"\}/u,
	);
	assert.match(
		info("mentor"),
		/\{\n {4}"work::evidence",\n {4}"work::evidence-capture",\n {4}"core"\n\}/u,
	);
});

void test("Mentor only inherits used evidence grants and never duplicates an existing grant", () => {
	const before = new Map(children);
	before.set(
		...moduleInfo("agent", '@ApplicationModule(allowedDependencies = {"evidence::capture"})'),
	);
	const caller = `${main}agent/context/WorkspaceContextBuilder.java`;
	before.set(caller, (before.get(caller) ?? "").replace("Request request;", ""));
	assert.doesNotMatch(project("all", before).get(descriptor("mentor")) ?? "", /evidence/u);
	before.set(
		...moduleInfo("mentor", '@ApplicationModule(allowedDependencies = {"evidence::capture"})'),
	);
	before.set(caller, children.get(caller) ?? "");
	assert.match(
		project("all", before).get(descriptor("mentor")) ?? "",
		/\{"work::evidence-capture"\}/u,
	);
});

void test("the proof rejects broader grants, restored children and changed evidence edits", () => {
	const direct = project("all", children);
	for (const [pkg, from, to] of [
		["operations", "delivery::notification-reports", "delivery::notification"],
		["integration.outline", "mentor::conversation-spi", "mentor::spi"],
		["integration.scm.github", "work::activity-spi", "work"],
		["mentor.conversation", 'NamedInterface("conversation")', "ApplicationModule"],
		["mentor", "work::evidence-capture", "work::chat-item"],
	] as const) {
		const move = plan("all", children);
		const after = new Map(direct);
		const file = descriptor(pkg);
		after.set(file, (direct.get(file) ?? "").replace(from, to));
		for (const [key, value] of move.names.edits.get(file) ?? []) {
			move.names.edits.get(file)?.set(key, value.replace(from, to));
		}
		assert.equal(prove(children, after, move).ok, false, pkg);
	}
});

void test("a nested interface cannot absorb an unrelated package or an open module", () => {
	const before = new Map(children);
	before.set(...moduleInfo("conversation.extra", '@NamedInterface("extra")'));
	assert.match(plan("all", before).names.blocked.join("\n"), /unknown nested interface extra/u);
	before.delete(descriptor("conversation.extra"));
	before.set(...moduleInfo("mentor.other", '@NamedInterface("conversation-spi")'));
	assert.match(
		plan("all", before).names.blocked.join("\n"),
		/interface collision conversation-spi/u,
	);
	before.set(
		...moduleInfo("conversation", "@ApplicationModule(type = ApplicationModule.Type.OPEN)"),
	);
	assert.throws(() => plan("all", before), /closed source module/u);
});

void test("team reads keep the project SPI without exposing project repositories", () => {
	const before = new Map([
		moduleInfo("project", closed),
		moduleInfo("project.spi", '@NamedInterface("spi")'),
		moduleInfo("mentor", '@ApplicationModule(allowedDependencies = {"project::spi"})'),
		[
			`${main}project/HostPairingRepository.java`,
			`package ${root}.project;\ninterface HostPairingRepository {}\n`,
		] as const,
	]);
	const after = project("all", before);
	assert.deepEqual(project("all", project("pilot", before)), after);
	assert.doesNotMatch(
		after.get(descriptor("workspaces.project")) ?? "",
		/ApplicationModule|NamedInterface/u,
	);
	assert.match(
		after.get(descriptor("workspaces.project.spi")) ?? "",
		/NamedInterface\("project-teams"\)/u,
	);
	assert.match(after.get(descriptor("mentor")) ?? "", /\{"workspaces::project-teams"\}/u);
	assert.ok(after.has(`${main}workspaces/project/HostPairingRepository.java`));
});
