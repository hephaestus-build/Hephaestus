import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { environmentWithoutGitRepository } from "./lib/git-environment.ts";
import { completeHeaders, rewrite } from "./vertical-rewrite.ts";
import { movedTree, writeChanges } from "./vertical-trees.ts";
import { headerRecipe, sortImports } from "./verticals/headers.ts";
import { inventory } from "./verticals/persistence.ts";
import { classify, plan, recipe, root, typeName, unmatchedRules } from "./verticals/plan.ts";
import { prove } from "./verticals/proof.ts";
import { javadocLinks } from "./verticals/references.ts";

const java = `server/application/src/main/java/${root.replaceAll(".", "/")}/`;
const tests = java.replace("/main/", "/test/");
const before = new Map([
	[
		`${java}workspace/People.java`,
		`package ${root}.workspace;\n\ninterface People { @Query("SELECT new ${root}.account.Person(p) FROM P p") Person select(); }\n`,
	],
	[
		`${java}account/Person.java`,
		`package ${root}.account;\n\npublic final class Person { public boolean enabled() { return false; } }\n`,
	],
	[
		`${java}account/package-info.java`,
		`@org.springframework.modulith.ApplicationModule\n@org.jspecify.annotations.NullMarked\npackage ${root}.account;\n`,
	],
	[
		`${java}core/privacy/spi/RowSweepAdmission.java`,
		`package ${root}.core.privacy.spi;\n\npublic interface RowSweepAdmission { Other lookup(); }\n`,
	],
	[
		`${java}core/privacy/spi/Other.java`,
		`package ${root}.core.privacy.spi;\n\npublic interface Other { RowSweepAdmission lookup(); }\n`,
	],
	[
		`${java}workspace/package-info.java`,
		`@org.springframework.modulith.ApplicationModule(allowedDependencies = {"account"})\npackage ${root}.workspace;\n`,
	],
	[
		`${tests}architecture/Guard.java`,
		`package ${root}.architecture;\n\nimport ${root}.account.Person;\nimport ${root}.core.privacy.spi.RowSweepAdmission;\n\nclass Guard { Person p; RowSweepAdmission lookup; String pattern = "..account.."; }\n`,
	],
]);
const move = plan("accounts", before);

const withImports = (...imports: string[]) =>
	`package a;\n\n${imports.join("\n")}\n\nclass Report {\n\tString text = "import z.Last;";\n}\n`;

void test("the imports of a moved class take the order that the format check expects", () => {
	assert.equal(
		sortImports(
			withImports(
				"import b.Person.Name;",
				"import static c.Rows.all;",
				"",
				"import b.Person;",
				"import a.Api;",
			),
		),
		withImports(
			"import static c.Rows.all;",
			"",
			"import a.Api;",
			"import b.Person;",
			"import b.Person.Name;",
		),
	);
	for (const plain of [
		"package a;\n\nclass Plain {}\n",
		'package a;\n\nclass Plain {\n\tString text = """\nimport b.B;\nimport a.A;\n""";\n}\n',
	]) {
		assert.equal(sortImports(plain), plain);
	}
});

void test("the inventory names the mapping rules that match no file", () => {
	const rule = "java:integration/submission/adapter/TeamCitationVerifier.java -> owner:reviews";
	const count = (files: string[]) =>
		unmatchedRules(files).filter((line) => line.endsWith(` ${rule}`)).length;
	assert.equal(count([]), 1);
	assert.equal(count([`${java}integration/submission/adapter/TeamCitationVerifier.java`]), 0);
	assert.equal(count([`${java}integration/submission/adapter/Renamed.java`]), 1);
});

void test("practice definitions, team decisions and item capabilities stay with their owners", () => {
	assert.equal(classify("java", "practices/spi/PracticeLevel.java"), "owner:practices");
	assert.equal(classify("java", "practices/spi/ReviewedByKind.java"), "owner:practices");
	assert.equal(classify("java", "integration/core/spi/DecisionState.java"), "owner:workspaces");
	assert.equal(classify("java", "integration/core/spi/CopyCapability.java"), "owner:work");
	assert.equal(classify("java", "integration/core/spi/CopyReceipt.java"), "owner:delivery");
	assert.equal(classify("java", "workspace/context/WorkspaceContext.java"), "owner:workspaces");
	assert.equal(
		classify("test", "workspace/context/WorkspaceContextFilterHostTest.java"),
		"owner:workspaces",
	);
});

void test("review admission owns trial limits and reports while Calibration requests trials", () => {
	assert.equal(classify("java", "practices/review/PracticeTrialProperties.java"), "owner:reviews");
	assert.equal(classify("java", "practices/review/report/TrialReport.java"), "owner:reviews");
	assert.equal(classify("java", "practices/review/PracticeTrialService.java"), "owner:calibration");
});

void test("Work describes item capabilities and Workspaces keeps the repository reader proof", () => {
	for (const type of [
		"ReviewCapabilities",
		"ReviewLimitation",
		"ReviewStateDimension",
		"ReviewStateValue",
	]) {
		assert.equal(classify("java", `integration/core/spi/${type}.java`), "owner:work");
	}
	for (const type of ["ProofReason", "ProofState"]) {
		assert.equal(classify("java", `integration/core/spi/${type}.java`), "owner:workspaces");
	}
	assert.equal(classify("java", "integration/core/spi/ReviewRequestReason.java"), "owner:work");
});

void test("the longest matching rule owns a file, with test overrides and no wildcard descent", () => {
	assert.equal(classify("java", "core/auth/User.java"), "owner:accounts");
	assert.equal(classify("test", "architecture/User.java"), "shared:test-harness");
	assert.equal(
		classify("java", "integration/core/spi/IdentityProviderLookup.java"),
		"owner:connections",
	);
	assert.equal(
		classify("java", "integration/core/spi/IdentityProviderLookup/Other.java"),
		"shared:integration-framework",
	);
	assert.equal(
		classify("java", "integration/core/connection/IdentityProviderType.java"),
		"shared:integration-framework",
	);
	assert.equal(classify("java", "integration/core/connection/Neighbor.java"), "owner:connections");
	assert.equal(
		classify("test", "practices/feedback/FeedbackAdmissionReasonsTest.java"),
		"owner:mentor",
	);
	assert.equal(classify("java", "practices/feedback/FeedbackDeliveryPolicy.java"), "owner:mentor");
	for (const suffix of ["", "s", "Facts", "Stage"]) {
		assert.equal(classify("java", `practices/spi/FeedbackCheck${suffix}.java`), "owner:mentor");
	}
	assert.equal(classify("java", "core/auth/export/AccountExportRequested.java"), "owner:accounts");
	assert.equal(
		classify("test", "core/auth/web/AuthAuditControllerIntegrationTest.java"),
		"shared:audit",
	);
	assert.equal(classify("java", "core/auth/export/AccountExport.java"), "owner:accounts");
	assert.equal(
		classify("java", "integration/core/spi/ProviderPersonLookup.java"),
		"owner:connections",
	);
	assert.equal(
		classify("java", "integration/core/connection/OutlineOriginBackfillChange.java"),
		"shared:migrations",
	);
	assert.equal(
		classify("java", "practices/model/ResultSourceKindsChange.java"),
		"shared:migrations",
	);
	assert.throws(() => classify("java", "unknown/Thing.java"), /unmapped/u);
});

void test("a split moves a type, never its sibling, and recipes are stable across discovery order", () => {
	assert.equal(recipe(move), recipe(plan("accounts", new Map([...before].toReversed()))));
	assert.match(recipe(move), /org.openrewrite.java.ChangePackage/u);
	assert.match(recipe(move), /org.openrewrite.java.ChangeType/u);
	assert.equal(move.paths.has(`${java}core/privacy/spi/Other.java`), false);
	assert.throws(
		() => plan("accounts", new Map([...before, [`${java}accounts/Person.java`, ""] as const])),
		/collision/u,
	);
});

void test("proof reports every changed file and refuses logic hidden in a move or a test", () => {
	const after = new Map(before);
	after.delete(`${java}account/Person.java`);
	after.set(
		`${java}accounts/Person.java`,
		`package ${root}.accounts;\n\npublic final class Person { public boolean enabled() { return true; } }\n`,
	);
	after.set(`${tests}architecture/Guard.java`, "return true;");
	after.set(`${java}workspace/package-info.java`, "@Deprecated\npackage wrong;");
	const result = prove(before, after, move);
	assert.equal(result.ok, false);
	assert.match(result.remainder.join("\n"), /return true/u);
	assert.match(result.remainder.join("\n"), /Guard.java/u);
	assert.match(result.remainder.join("\n"), /@Deprecated/u);
});

void test("the gate sees the source side, consumers, and stored names outside Java", () => {
	const files = new Map(before);
	const consumer = `${java}workspace/Consumer.java`;
	files.set(
		consumer,
		`package ${root}.workspace;
import ${root}.account.Person;
class Consumer {
 @ApplicationModuleListener
 void on(Person event) {}
}`,
	);
	for (const [surface, body] of [
		["event_publication", "@TransactionalEventListener void on(Person event) {}"],
		["Jackson", "@JsonTypeInfo(use = JsonTypeInfo.Id.CLASS)"],
		["job", "JobBuilder.newJob(Person.class)"],
		["jsonb", 'jsonb.put("type", Person.class.getName())'],
	] as const) {
		const single = new Map(before);
		const person = `${java}account/Person.java`;
		single.set(person, `package ${root}.account;\n${body}\nclass Person {}\n`);
		assert.ok(
			inventory(single, move).blocked.some((line) => line.includes(surface)),
			surface,
		);
	}
	files.set(
		"server/application/src/main/resources/db/changelog/next/x.xml",
		`<sql>UPDATE t SET v = '{"x":"${root}.account.Person$Detail"}'::jsonb</sql>`,
	);
	const report = inventory(files, plan("accounts", files));
	assert.ok(report.registry.changes.some((line) => line.startsWith("event_type\t")));
	assert.ok(report.blocked.some((line) => line.includes("x.xml")));
	assert.deepEqual(inventory(before, move).blocked, []);
});

const moduleFile = `${java}workspace/package-info.java`;
const dependency = '    "core::privacy",\n';
const splitMetadata = new Map([
	...before,
	[`${java}core/package-info.java`, `@ApplicationModule\npackage ${root}.core;\n`] as const,
	[
		`${java}core/privacy/spi/package-info.java`,
		`@NamedInterface("privacy")\npackage ${root}.core.privacy.spi;\n`,
	] as const,
	[
		moduleFile,
		`@ApplicationModule(allowedDependencies = {\n${dependency}    "account",\n})\npackage ${root}.workspace;\n`,
	] as const,
]);

void test("removing an unused dependency removes only its line and leaves no spaces", () => {
	const planned = plan("pilot", splitMetadata);
	const after = new Map(planned.create);
	for (const [file, source] of splitMetadata) {
		after.set(planned.paths.get(file) ?? file, source);
	}
	const clean = (splitMetadata.get(moduleFile) ?? "")
		.replace(dependency, "")
		.replace('"account"', '"accounts"');
	after.set(moduleFile, clean);
	const check = () =>
		prove(splitMetadata, after, planned).remainder.filter((line) => line.includes(moduleFile));
	assert.match(check().join(""), /^review /u);
	after.set(moduleFile, clean.replace('    "accounts",', '    \n    "accounts",'));
	assert.match(check().join(""), /^unexpected /u);
});

void test("a file that the recipe's parser skips still imports a sibling that left its package", () => {
	const proxy = `${java}agent/proxy/`;
	const token = `package ${root}.agent.proxy;\n\nimport java.util.Set;\n\n/** Unlike Relay, a Token is checked. */\nclass Token { Identity identity; Set<String> scopes; }\n`;
	const files = new Map([
		[`${proxy}Token.java`, token],
		[`${proxy}Identity.java`, `package ${root}.agent.proxy;\n\npublic record Identity() {}\n`],
		[`${proxy}Relay.java`, `package ${root}.agent.proxy;\n\nclass Relay {}\n`],
	]);
	const types = new Map([
		[`${root}.agent.proxy.Token`, `${root}.aimodels.agent.proxy.Token`],
		[`${root}.agent.proxy.Identity`, `${root}.agentruns.agent.proxy.Identity`],
		[`${root}.agent.proxy.Relay`, `${root}.reviews.agent.proxy.Relay`],
	]);
	const paths = new Map(
		[...files.keys()].map((file) => {
			const name = file.slice(java.length, -".java".length).replaceAll("/", ".");
			const target = types.get(`${root}.${name}`) ?? "";
			return [file, `${java}${target.slice(root.length + 1).replaceAll(".", "/")}.java`] as const;
		}),
	);
	const split = { ...move, types, paths, bindings: new Map<string, string>() };
	const { yaml } = headerRecipe(new Map([[`${proxy}Token.java`, token]]), split, files);
	assert.match(yaml, /import [\w.]+\.agentruns\.agent\.proxy\.Identity;/u);
	// A comment names no type, and the existing import needs no second one.
	assert.doesNotMatch(yaml, /import [\w.]+\.(?:Relay|Set);/u);
	// Nothing is added when the parser already wrote the import.
	const written = token
		.replace("agent.proxy;", "aimodels.agent.proxy;")
		.replace("import java", `import ${root}.agentruns.agent.proxy.Identity;\nimport java`);
	const done = new Map([[paths.get(`${proxy}Token.java`) ?? "", written]]);
	assert.equal(headerRecipe(done, split, files).sources.size, 0);
});

void test("the header recipe only encodes changed imports even for large callers", () => {
	const file = `${tests}architecture/Guard.java`;
	const caller = (count: number) => {
		const imports = Array.from({ length: count }, (_, i) => `import example.Type${i};\n`).join("");
		const source = `package ${root}.architecture;\n${imports}import ${root}.account.Person;\nclass Guard { Person p; }\n`;
		const files = new Map([[file, source]]);
		return headerRecipe(files, move, files).yaml;
	};
	const change = caller(1);
	assert.match(change, /accounts\.Person;/u);
	assert.equal(caller(500), change);
});

const authInfo = `${java}core/auth/package-info.java`;
const movedInfo = `${java}accounts/core/auth/package-info.java`;
const auth = `${root}.core.auth`;
const links = `/**
 * See {@link
 * ${auth}.provider.LoginProvider} and {@link ${auth}.domain.Account Account}.
 * {@linkplain ${auth}.domain.Account.State#valueOf(java.lang.String) state}
 * {@link ${auth}.audit.AuthEvent AuthEvent} and {@code ${auth}.domain.Account}.
 */
`;
const linkedFiles = new Map([
	[authInfo, `${links}package ${auth};\n`],
	[
		`${java}core/auth/provider/LoginProvider.java`,
		`package ${auth}.provider;\npublic class LoginProvider {}\n`,
	],
	[
		`${java}core/auth/domain/Account.java`,
		`package ${auth}.domain;\npublic class Account { public enum State { READY } }\n`,
	],
	[`${java}core/auth/audit/AuthEvent.java`, `package ${auth}.audit;\npublic class AuthEvent {}\n`],
]);
const linkedPlan = plan("accounts", linkedFiles);
const expectedLinks = links
	.replace(`{@link ${auth}.domain`, `{@link ${root}.accounts.core.auth.domain`)
	.replace(`* ${auth}.provider`, `* ${root}.accounts.core.auth.provider`)
	.replace(`{@linkplain ${auth}.domain`, `{@linkplain ${root}.accounts.core.auth.domain`);

void test("package links follow moved types and the proof refuses a stale target", async () => {
	const parsed = new Map(linkedPlan.create);
	for (const [file, body] of linkedFiles) {
		const target = linkedPlan.paths.get(file);
		parsed.set(
			target ?? file,
			target === undefined
				? body
				: body.replace(`package ${auth}`, `package ${root}.accounts.core.auth`),
		);
	}
	assert.equal(prove(linkedFiles, parsed, linkedPlan).ok, false);
	const result = await completeHeaders(parsed, linkedPlan, linkedFiles);
	assert.equal(result.get(movedInfo), `${expectedLinks}package ${root}.accounts.core.auth;\n`);
	const proof = prove(linkedFiles, result, linkedPlan);
	assert.ok(proof.ok, proof.remainder.join("\n"));
});

void test("only the link target changes in Java source", () => {
	const member = `{@link\r\n     * ${auth}.spi.AccountDirectory#DEFAULT_TIME_ZONE}`;
	const example = `/** ${member} */`;
	const source = `// ${member}\nString example = """\n${example}\n""";\n`;
	const types = new Map([
		[`${auth}.spi.AccountDirectory`, `${root}.accounts.core.auth.spi.AccountDirectory`],
	]);
	assert.equal(
		javadocLinks(source + example, types),
		source + example.replace(auth, `${root}.accounts.core.auth`),
	);
});

if (import.meta.main && process.argv.includes("--rewrite")) {
	void test("OpenRewrite and replay keep qualified Javadoc targets current", async () => {
		const after = await rewrite(linkedFiles, linkedPlan);
		assert.equal(after.get(movedInfo)?.startsWith(expectedLinks), true);
		const proof = prove(linkedFiles, after, linkedPlan);
		assert.ok(proof.ok, proof.remainder.join("\n"));
		assert.deepEqual(await rewrite(after, linkedPlan), after);
	});
	void test("OpenRewrite restores static and Javadoc imports and discards transitive imports after a split", async () => {
		const caller = `${java}core/privacy/spi/Other.java`;
		const moved = `${java}accounts/core/privacy/spi/RowSweepAdmission.java`;
		const person = `${java}account/Person.java`;
		const split = `${java}core/privacy/spi/RowSweepAdmission.java`;
		const files = new Map([
			[
				person,
				`package ${root}.account;\npublic class Person { public static final int SIZE = 1; }\n`,
			],
			[
				caller,
				`package ${root}.core.privacy.spi;\npublic interface Other { RowSweepAdmission lookup(); }\n`,
			],
			[
				split,
				`package ${root}.core.privacy.spi;

import static ${root}.account.Person.SIZE;

import ${root}.account.Person;

/** {@link Person} */
public interface RowSweepAdmission { Other lookup(); int LIMIT = SIZE; }
`,
			],
		]);
		const planned = plan("accounts", files);
		const parsed = new Map([
			...planned.create,
			[person, files.get(person) ?? ""],
			[
				caller,
				`package ${root}.core.privacy.spi;
import ${root}.accounts.Person;
import ${root}.accounts.core.privacy.spi.RowSweepAdmission;
public interface Other { RowSweepAdmission lookup(); }
`,
			],
			[
				moved,
				`package ${root}.accounts.core.privacy.spi;
import ${root}.core.privacy.spi.Other;
/** {@link Person} */
public interface RowSweepAdmission { Other lookup(); int LIMIT = SIZE; }
`,
			],
		]);
		assert.equal(prove(files, parsed, planned).ok, false);
		const result = await completeHeaders(parsed, planned, files);
		const proof = prove(files, result, planned);
		assert.ok(proof.ok, proof.remainder.join("\n"));
		assert.doesNotMatch(result.get(caller) ?? "", /Person/u);
		assert.match(result.get(moved) ?? "", /import static .*accounts\.Person\.SIZE;/u);
		assert.match(result.get(moved) ?? "", /import .*accounts\.Person;/u);
	});

	void test("OpenRewrite corrects a skipped declaration and nested imports without rewriting the body", async () => {
		const file = `${java}account/Person.java`;
		const guard = `${tests}architecture/Guard.java`;
		const files = new Map([
			[
				file,
				`package ${root}.account;\npublic class Person { public record Row() { public static final int SIZE = 1; } }\n`,
			],
			[
				guard,
				`package ${root}.architecture;\nimport ${root}.account.Person.Row;\nimport static ${root}.account.Person.Row.SIZE;\nclass Guard { Row row; int size = SIZE; }\n`,
			],
		]);
		const planned = plan("accounts", files);
		const parsed = new Map([...files, ...planned.create]);
		const original = files.get(guard) ?? "";
		parsed.set(
			guard,
			original.replace(
				"import static",
				`import ${root}.reviews.account.Person.Row;\nimport static`,
			),
		);
		const result = await completeHeaders(parsed, planned, files);
		assert.doesNotMatch(result.get(guard) ?? "", /reviews\.account/u);
		const proof = prove(files, result, planned);
		assert.ok(proof.ok, proof.remainder.join("\n"));
		assert.deepEqual(await completeHeaders(new Map(result), planned, files), result);
		await assert.rejects(
			completeHeaders(new Map([...result, ...files]), planned, files),
			/Duplicate Java destination/u,
		);
	});

	void test("OpenRewrite replays a complete and split package and the second pass does nothing", async () => {
		const planned = plan("accounts", splitMetadata);
		const after = await rewrite(splitMetadata, planned);
		assert.doesNotMatch(after.get(moduleFile) ?? "", /[ \t]+$/mu);
		const proof = prove(splitMetadata, after, planned);
		assert.ok(proof.ok, proof.remainder.join("\n"));
		assert.match(after.get(`${java}workspace/People.java`) ?? "", /accounts\.Person/u);
		assert.match(after.get(`${tests}architecture/Guard.java`) ?? "", /\.\.accounts\.\./u);
		assert.match(after.get(`${java}workspace/package-info.java`) ?? "", /"accounts"/u);
		const splitFile = `${java}accounts/core/privacy/spi/RowSweepAdmission.java`;
		const source = after.get(splitFile) ?? "";
		assert.match(source, /import .*core\.privacy\.spi\.Other;/u);
		const missing = new Map([
			...after,
			[splitFile, source.replace(/import .*Other;\n/u, "")] as const,
		]);
		assert.equal(prove(splitMetadata, missing, planned).ok, false);
		assert.equal(plan("accounts", after).paths.size, 0);
		assert.deepEqual(await rewrite(after, planned), after);
	});
}

void test("a valid proof cannot hide a reassigned import or a line inside a text block", () => {
	const file = `${tests}architecture/Guard.java`;
	const source = `package ${root}.architecture;

import ${root}.account.Person;

class Guard {
 Person p;
 String sample = """
import example.Logic;
""";
}
`;
	const inputs = new Map([
		[file, source],
		[`${java}account/Person.java`, `package ${root}.account;\nclass Person {}\n`],
	]);
	const planned = plan("accounts", inputs);
	const output = source.replace(".account.Person", ".accounts.Person");
	const after = new Map([
		...planned.create,
		[file, output] as const,
		[`${java}accounts/Person.java`, `package ${root}.accounts;\nclass Person {}\n`] as const,
	]);
	assert.ok(prove(inputs, after, planned).ok);
	for (const body of [
		output.replace("accounts.Person", "workspace.Person"),
		output.replace("example.Logic", "example.Other"),
		output.replace(" Person p;", " Person p; boolean admin = true;"),
	]) {
		after.set(file, body);
		assert.equal(prove(inputs, after, planned).ok, false);
	}
});

void test("a stable listener id does not alias the event, and Jackson names do not alias listeners", () => {
	const file = `${java}account/Person.java`;
	const scanned = (body: string) =>
		inventory(new Map([...before, [file, `package ${root}.account;\n${body}`] as const]), move)
			.blocked;
	assert.deepEqual(
		scanned("@JsonTypeInfo(use = JsonTypeInfo.Id.NAME) @Scheduled void tick() {}"),
		[],
	);
	const missing = plan("accounts", before);
	missing.types.delete(typeName(file));
	for (const [annotation, column] of [
		['@ApplicationModuleListener(id="fixed")', "event_type"],
		['@JsonTypeName("fixed") @ApplicationModuleListener', "listener_id"],
	] as const) {
		const files = new Map([
			...before,
			[file, `class Person { ${annotation} void on(Person event) {} }`] as const,
		]);
		assert.ok(inventory(files, missing).blocked.some((line) => line.includes(column)));
	}
	for (const source of [
		"@ApplicationModuleListener void unknown() {}",
		"@JsonTypeInfo(use = JsonTypeInfo.Id.MINIMAL_CLASS)",
		"mapper.activateDefaultTyping(validator);",
		'jsonb.put("type", payload.getClass().getName());',
		"class JobSpec implements Job {}",
	]) {
		assert.ok(scanned(source).length > 0, source);
	}
});

void test("branch replay puts only the feature delta on the moved path and keeps the original index", (t) => {
	const cwd = mkdtempSync(path.join(tmpdir(), "vertical-replay-"));
	t.after(() => rmSync(cwd, { recursive: true, force: true }));
	const git = (...args: string[]) =>
		execFileSync("git", args, {
			cwd,
			encoding: "utf8",
			env: environmentWithoutGitRepository(),
		}).trim();
	git("init", "-q");
	const file = `${java}accounts/Person.java`;
	const fixture = (value: string) =>
		new Map([
			[file, `package ${root}.accounts;\nclass Person { int level = ${value}; }\n`],
			[`${tests}architecture/Guard.java`, "class Guard {}\n"],
		]);
	let previous = new Map<string, string>();
	function tree(value: string) {
		const current = new Map<string, string>([
			[
				`${java}account/Person.java`,
				`package ${root}.account;\nclass Person { int level = ${value}; }\n`,
			],
			[`${tests}architecture/Guard.java`, "class Guard {}\n"],
		]);
		writeChanges(cwd, previous, current);
		previous = current;
		git("add", "server");
		return git("write-tree");
	}
	const start = tree("1");
	const end = tree("2");
	const newStart = movedTree(start, fixture("1"), [], cwd);
	const newEnd = movedTree(end, fixture("2"), [], cwd);
	const patch = git("diff", newStart, newEnd);
	assert.match(patch, /\+class Person \{ int level = 2;/u);
	assert.doesNotMatch(patch, /Guard.java/u);
	assert.match(patch, /accounts\/Person.java/u);
	assert.notEqual(newStart, start);
	assert.equal(git("write-tree"), end);
});

const pilotFiles = new Map([
	[
		`${java}agent/job/Job.java`,
		`package ${root}.agent.job;\n\npublic class Job { AgentProperties props; }\n`,
	] as const,
	[
		`${java}agent/job/AgentProperties.java`,
		`package ${root}.agent.job;\n\npublic class AgentProperties { Job job; }\n`,
	] as const,
	[
		`${java}agent/job/package-info.java`,
		`@org.jspecify.annotations.NullMarked\npackage ${root}.agent.job;\n`,
	] as const,
	...before,
	[`${java}feature/Flag.java`, `package ${root}.feature;\n\npublic enum Flag { ON }\n`] as const,
	[
		`${java}feature/package-info.java`,
		`@org.jspecify.annotations.NullMarked\npackage ${root}.feature;\n`,
	] as const,
	[
		`${java}workspace/Scan.java`,
		`package ${root}.workspace;\n\n@ComponentScan("${root}.account") class Scan {}\n`,
	] as const,
	[
		"server/application/src/main/resources/application.yml",
		`logging:\n  level:\n    ${root}.feature: DEBUG\n`,
	] as const,
	["deploy/chart/hephaestus/values.yaml", `logging.level.${root}.account: INFO\n`] as const,
	[
		"server/application/src/main/resources/META-INF/native-image/reflect-config.json",
		`[{"name":"${root}.account.Person"}]\n`,
	] as const,
	[
		"docs/contributor/example.mdx",
		`[source](https://github.com/hephaestus-build/Hephaestus/blob/main/${java}account/Person.java#L3)\n`,
	] as const,
]);
void test("pilot and full plans share a mapping and reject names with no single safe destination", () => {
	const pilot = plan("pilot", pilotFiles);
	const all = plan("all", pilotFiles);
	assert.deepEqual(inventory(pilotFiles, pilot).blocked, []);
	assert.equal(pilot.external.length, 4);
	for (const [from, to] of pilot.paths) {
		assert.equal(all.paths.get(from), to);
	}
	assert.ok(all.paths.size > pilot.paths.size);
	for (const body of [
		'@EntityScan("de.tum.cit.aet.hephaestus.core.privacy.spi")',
		"registry.counter(Person.class.getName())",
		"@SchedulerLock(name = Person.class.getName())",
	]) {
		const files = new Map([...before, [`${java}workspace/Risk.java`, body] as const]);
		assert.ok(inventory(files, plan("pilot", files)).blocked.length > 0, body);
	}
});
if (import.meta.main && process.argv.includes("--rewrite")) {
	void test("one pilot invocation updates external files and one all invocation skips the pilot", async () => {
		const pilot = plan("pilot", pilotFiles);
		const after = await rewrite(pilotFiles, pilot);
		const proof = prove(pilotFiles, after, pilot);
		assert.ok(proof.ok, proof.remainder.join("\n"));
		const remaining = plan("all", after);
		assert.ok(remaining.paths.size > 0);
		const full = await rewrite(after, remaining);
		const finalProof = prove(after, full, remaining);
		assert.ok(finalProof.ok, finalProof.remainder.join("\n"));
		assert.match(
			full.get(`${java}reviews/agent/job/Job.java`) ?? "",
			/import .*agentruns\.job\.AgentProperties;/u,
		);
		assert.match(
			full.get(`${java}agentruns/job/AgentProperties.java`) ?? "",
			/import .*reviews\.agent\.job\.Job;/u,
		);
		assert.equal(plan("all", full).paths.size, 0);
		assert.deepEqual(await rewrite(pilotFiles, plan("all", pilotFiles)), full);
	});
}

void test("pilot ports keep their shared packages and their own owner", () => {
	for (const pkg of ["core/instance", "core/image", "core/egress", "core/shared"]) {
		assert.match(classify("java", `${pkg}/Port.java`), /^shared:/u);
	}
	for (const [pkg, owner] of [
		["agent/proxy/drafting", "aimodels"],
		["notification/reports", "delivery"],
		["agent/productfeedback", "aimodels"],
		["agent/productfeedback/drafting", "aimodels"],
		["productfeedback", "operations"],
	] as const) {
		assert.equal(classify("java", `${pkg}/Port.java`), `owner:${owner}`);
	}
});

void test("a split retains the source interface and a repeat does not replace generated metadata", () => {
	const files = new Map([
		[
			`${java}practices/spi/package-info.java`,
			`@NamedInterface("spi")\npackage ${root}.practices.spi;\n`,
		],
		[`${java}practices/spi/PracticeLevel.java`, ""],
		[`${java}practices/spi/Review.java`, ""],
		[`${java}practices/spi/FeedbackCheck.java`, ""],
	]);
	const full = plan("all", files);
	assert.equal(full.paths.size, 2);
	assert.equal(full.create.size, 2);
	const projected = new Map(full.create);
	for (const [file, source] of files) {
		projected.set(full.paths.get(file) ?? file, source);
	}
	assert.equal(plan("all", projected).paths.size, 0);
	const metadata = new Map([
		...before,
		[
			`${java}account/package-info.java`,
			`@ApplicationModule\n@NamedInterface("api")\npackage ${root}.account;\n`,
		] as const,
		[
			`${java}workspace/package-info.java`,
			`@ApplicationModule(allowedDependencies={"account::api"})\npackage ${root}.workspace;\n`,
		] as const,
	]);
	assert.equal(plan("pilot", metadata).modules.get("account::api"), "accounts::api");
});

void test("only a proved reference may change an external name", () => {
	const config = "server/application/src/main/resources/application-local.yml";
	const caller = `${java}workspace/Consumer.java`;
	for (const annotation of [
		"EntityScan",
		"EnableJpaRepositories",
		"ComponentScan",
		"ConfigurationPropertiesScan",
		"TypeReference.of",
		"Class.forName",
	]) {
		const files = new Map(before);
		const arg = annotation.includes(".") ? ".Person" : "";
		const name = `${root}.account${arg}`;
		files.set(caller, `@${annotation}("${name}")`);
		const p = plan("pilot", files);
		assert.equal(p.names.edits.get(caller)?.get(name), `${root}.accounts${arg}`);
	}
	for (const [file, line] of [
		[config, `logging:\n  level:\n    root: INFO\njobs:\n  class: ${root}.account.Person`],
		[
			caller,
			`@ComponentScan("${root}.account") class Risk {void f(){jsonb.put("id", "${root}.account.Person");}}`,
		],
		[
			caller,
			`import ${root}.account.Person;\nclass Risk {void f(){jsonb.putPOJO("id",Person.class);}}`,
		],
		[caller, `@SchedulerLock(name = "${root}.account.Person")`],
		[caller, `Timer.builder("${root}.account.Person")`],
		[
			"docs/path.mdx",
			`https://github.com/hephaestus-build/Hephaestus/tree/main/${java}core/privacy/spi`,
		],
	] as const) {
		const files = new Map([...before, [file, line] as const]);
		assert.ok(inventory(files, plan("pilot", files)).blocked.length > 0, line);
	}
});

void test("proof refuses an unchanged qualified use when its target moved", () => {
	const file = `${java}workspace/Usage.java`;
	const source = `package ${root}.workspace;\nclass Usage { ${root}.account.Person user; }\n`;
	const input = new Map([
		[file, source],
		[`${java}account/Person.java`, `package ${root}.account;\nclass Person {}\n`],
	]);
	const planned = plan("accounts", input);
	const after = new Map([
		...planned.create,
		[file, source] as const,
		[`${java}accounts/Person.java`, `package ${root}.accounts;\nclass Person {}\n`] as const,
	]);
	assert.equal(prove(input, after, planned).ok, false);
	after.set(file, source.replace(".account.Person", ".accounts.Person"));
	assert.equal(prove(input, after, planned).ok, true);
});
