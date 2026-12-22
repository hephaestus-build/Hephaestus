import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { environmentWithoutGitRepository } from "./lib/git-environment.ts";
import { settleByHand } from "./move-vertical.ts";
import { movedTree, writeChanges } from "./vertical-trees.ts";
import { application } from "./verticals/paths.ts";
import { inventory } from "./verticals/persistence.ts";
import {
	packageName,
	placed,
	plan,
	renamed,
	root,
	type Sources,
	typeName,
	unmatchedHomes,
	withNestedNames,
} from "./verticals/plan.ts";
import { prove } from "./verticals/proof.ts";
import { javadocLinks } from "./verticals/references.ts";
import { rewrite, sortImports } from "./verticals/rewrite.ts";

import homes from "./verticals/homes.json" with { type: "json" };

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
		`${java}core/authority/spi/AccountGenerations.java`,
		`package ${root}.core.authority.spi;\n\npublic interface AccountGenerations { AuthorityGenerations lookup(); }\n`,
	],
	[
		`${java}core/authority/spi/AuthorityGenerations.java`,
		`package ${root}.core.authority.spi;\n\npublic interface AuthorityGenerations { AccountGenerations lookup(); }\n`,
	],
	[
		`${java}workspace/package-info.java`,
		`@org.springframework.modulith.ApplicationModule(allowedDependencies = {"account"})\npackage ${root}.workspace;\n`,
	],
	[
		`${tests}architecture/Guard.java`,
		`package ${root}.architecture;\n\nimport ${root}.account.Person;\nimport ${root}.core.authority.spi.AccountGenerations;\n\nclass Guard { Person p; AccountGenerations lookup; String pattern = "..account.."; }\n`,
	],
]);
const move = plan(before);

/** Applies the move. The proof computes its expectation apart from the rewrite, so it must accept the result. */
function moved(files: Sources) {
	const planned = plan(files);
	const after = rewrite(files, planned);
	const { change } = inventory(files, planned).registry;
	if (change) {
		after.set(change.file, change.xml);
	}
	const proof = prove(files, after, planned);
	assert.ok(proof.ok, proof.remainder.join("\n"));
	assert.equal(plan(after).paths.size, 0);
	return after;
}

void test("the imports of a moved class take the order that the format check expects", () => {
	assert.equal(
		sortImports([
			"import b.Person.Name;",
			"import static c.Rows.all;",
			"import b.Person;",
			"import a.Api;",
			"import b.Person;",
		]),
		[
			"import static c.Rows.all;",
			"",
			"import a.Api;",
			"import b.Person;",
			"import b.Person.Name;",
			"",
		].join("\n"),
	);
	assert.equal(sortImports([]), "");
});

void test("the inventory names the homes that match no file, and accepts any earlier name", () => {
	const missing = "unmatched home java:connections.integration.core.spi.IdentityProviderLookup";
	const open = (...files: string[]) =>
		unmatchedHomes(files.map((file) => `${java}${file}.java`)).includes(missing);
	assert.equal(open(), true);
	assert.equal(open("connections/integration/core/spi/IdentityProviderLookup"), false);
	assert.equal(open("integration/core/spi/IdentityProviderLookup"), false);
	assert.equal(open("connections/integration/core/spi/Renamed"), true);
});

/** The final folder of a class, from the name that it had before the first move. */
function home(file: string, space: "java" | "test" = "java") {
	return path.posix.dirname(placed(space, `${file}.java`));
}

void test("practice definitions, team decisions and item capabilities stay with their owners", () => {
	assert.equal(home("practices/spi/PracticeLevel"), "practices/spi");
	assert.equal(home("practices/spi/ReviewedByKind"), "practices/spi");
	assert.equal(home("integration/core/spi/DecisionState"), "workspaces/spi");
	assert.equal(home("integration/core/spi/CopyCapability"), "work/spi");
	assert.equal(home("integration/core/spi/CopyReceipt"), "delivery/spi");
	assert.equal(home("workspace/context/WorkspaceContext"), "workspaces/context");
	assert.equal(
		home("workspace/context/WorkspaceContextFilterHostTest", "test"),
		"workspaces/context",
	);
});

void test("Connections publishes contracts and keeps its beans inside", () => {
	assert.equal(home("connections/spi/IntegrationRef"), "connections/provider");
	assert.equal(home("connections/events/ConnectionLifecycleEvent"), "connections/connection");
	assert.equal(home("connections/spi/ConnectionStrategy"), "connections/provider");
	assert.equal(home("connections/handler/IntegrationMessageHandler"), "connections/inbox");
	assert.equal(home("connections/handler/EventPayloadDeserializer"), "connections/inbox");
	assert.equal(home("connections/consumer/DeliveryInbox"), "connections/inbox");
	assert.equal(home("connections/connection/api/ConnectionController"), "connections/connection");
	assert.equal(
		home("connections/connection/api/ProviderResourceRepairController"),
		"connections/cleanup",
	);
	assert.equal(
		home("connections/scm/gitlab/webhook/GitLabRouteCredential"),
		"connections/provider/gitlab/webhook",
	);
	assert.equal(home("connections/outline/client/OutlineAccess"), "connections/provider/outline");
});

void test("each class of the former frameworks has the owner that uses it", () => {
	assert.equal(home("delivery/framework/IntegrationFrameworkBootstrap"), "work/registry");
	assert.equal(home("work/framework/IntegrationManifestRegistry"), "work/registry");
	assert.equal(home("work/framework/CronSchedules"), "work/sync");
	assert.equal(home("workspaces/framework/SyncSchedulerProperties"), "workspaces/resource");
	assert.equal(home("workspaces/handler/IntegrationDispatchScope"), "workspaces/resource");
});

void test("a class that moved twice follows each step to its last place", () => {
	// mapping.json, then the home of the first move, then the home of this one.
	assert.equal(home("integration/core/framework/IntegrationFrameworkBootstrap"), "work/registry");
	assert.equal(home("integration/core/spi/ConnectionStrategy"), "connections/provider");
	assert.equal(home("integration/core/consumer/DeliveryInbox"), "connections/inbox");
});

void test("a debt list follows a class, and a type inside it, to the new name that homes.json gives", () => {
	const names = new Map([
		["billing.invoice.Bill", "Invoice"],
		["billing.invoice.Bill$Row", "Line"],
	]);
	assert.equal(renamed("billing/invoice/Bill.java", names), "billing/invoice/Invoice.java");
	assert.equal(renamed("billing/invoice/Billing.java", names), "billing/invoice/Billing.java");
	assert.equal(
		withNestedNames(
			`${root}.billing.invoice.Bill$Row x1\n${root}.billing.invoice.Bill$Rows x2`,
			() => undefined,
			names,
		),
		`${root}.billing.invoice.Bill$Line x1\n${root}.billing.invoice.Bill$Rows x2`,
	);
});

void test("a debt list follows a nested type to a class of its own only when it left its old class", () => {
	const names = new Map([["billing.invoice.Bill$Tax", "billing.tax.Tax"]]);
	const listed = `${root}.billing.invoice.Bill$Tax x1\n${root}.billing.invoice.Bill$TaxCode x1`;
	const followed = (files: ReadonlyMap<string, string>) =>
		withNestedNames(listed, (file) => files.get(file), names);
	const old = "billing/invoice/Bill.java";
	const own = "billing/tax/Tax.java";
	assert.equal(
		followed(
			new Map([
				[own, "public record Tax() {}"],
				[old, "class Bill { record TaxCode() {} }"],
			]),
		),
		`${root}.billing.tax.Tax x1\n${root}.billing.invoice.Bill$TaxCode x1`,
	);
	assert.equal(
		followed(
			new Map([
				[own, "public record Tax() {}"],
				[old, "class Bill { record Tax() {} }"],
			]),
		),
		listed,
	);
	assert.equal(followed(new Map([[old, "class Bill {}"]])), listed);
});

void test("every home leads to a last place", () => {
	for (const type of [
		...Object.keys(homes.types),
		...Object.keys(homes.packages).map((pkg) => `${pkg}.Any`),
	]) {
		assert.doesNotThrow(() => home(type.replaceAll(".", "/")), type);
	}
	for (const type of Object.keys(homes.tests)) {
		assert.doesNotThrow(() => home(type.replaceAll(".", "/"), "test"), type);
	}
});

void test("a decision settles one open name, and stops the move once nothing asks for it", () => {
	const open = ["ArchUnit package .a.. in A.java", "stored name b in b.xml"];
	assert.deepEqual(settleByHand(open, { "stored name b in b.xml": "It stays." }), {
		blocked: ["ArchUnit package .a.. in A.java"],
		entries: ["settle by hand stored name b in b.xml: It stays."],
	});
	assert.deepEqual(settleByHand([], { "stored name b in b.xml": "It stays." }), {
		blocked: ["settled by hand, but not open: stored name b in b.xml"],
		entries: [],
	});
	assert.deepEqual(settleByHand(open, {}), { blocked: open, entries: [] });
});

void test("the name that an earlier publication move wrote stays, and another changelog stops", () => {
	const dir = `${application}src/main/resources/db/changelog/next/`;
	const row = `<sql>'${root}.core.authority.spi.AccountGenerations'</sql>`;
	const earlier = `${dir}20261220123710-move-pilot.xml`;
	assert.equal(moved(new Map([...before, [earlier, row]])).get(earlier), row);
	const other = `${dir}20261220123710-fix-move-pilot-rows.xml`;
	assert.equal(plan(new Map([...before, [other, row]])).names.blocked.length, 1);
});

void test("the imports of a package description can end the file", () => {
	const file = `${java}account/export/package-info.java`;
	const source = `@NullMarked\npackage ${root}.account.export;\n\nimport org.jspecify.annotations.NullMarked;\n`;
	const after = moved(
		new Map([
			...before,
			[file, source],
			[`${java}account/export/Part.java`, `package ${root}.account.export;\n\nclass Part {}\n`],
		]),
	);
	assert.equal(
		after.get(`${java}accounts/export/package-info.java`),
		source.replace(".account.", ".accounts."),
	);
});

void test("review admission owns trial limits and reports while Calibration requests trials", () => {
	assert.equal(home("practices/review/PracticeTrialProperties"), "reviews/review");
	assert.equal(home("practices/review/report/TrialReport"), "reviews/review/report");
	assert.equal(home("practices/review/PracticeTrialService"), "calibration/review");
});

void test("Work describes item capabilities and Workspaces keeps the repository reader proof", () => {
	for (const type of [
		"ReviewCapabilities",
		"ReviewLimitation",
		"ReviewStateDimension",
		"ReviewStateValue",
		"ReviewRequestReason",
	]) {
		assert.equal(home(`integration/core/spi/${type}`), "work/spi");
	}
	for (const type of ["ProofReason", "ProofState"]) {
		assert.equal(home(`integration/core/spi/${type}`), "workspaces/spi");
	}
});

void test("Delivery purges the outbox and Agent Runs purges the runs", () => {
	assert.equal(home("agentruns/run/ActionPurgeContributor"), "delivery/adapter");
	assert.equal(home("agentruns/run/AgentRunPurgeContributor"), "agentruns/run");
});

void test("the most specific home places a class, with test overrides and no descent from a type", () => {
	assert.equal(home("core/auth/User"), "accounts/auth");
	assert.equal(home("architecture/User", "test"), "architecture");
	assert.equal(home("integration/core/spi/IdentityProviderLookup"), "accounts/identity/spi");
	assert.equal(
		home("integration/core/spi/IdentityProviderLookup/Other"),
		"connections/spi/IdentityProviderLookup",
	);
	assert.equal(home("integration/core/connection/IdentityProviderType"), "accounts/identity/spi");
	assert.equal(home("integration/core/connection/Neighbor"), "connections/connection");
	assert.equal(home("practices/feedback/FeedbackAdmissionReasonsTest", "test"), "mentor/feedback");
	assert.equal(home("practices/feedback/FeedbackDeliveryPolicy"), "mentor/feedback");
	for (const suffix of ["", "s", "Facts", "Stage"]) {
		assert.equal(home(`practices/spi/FeedbackCheck${suffix}`), "mentor/spi");
	}
	assert.equal(home("core/auth/export/AccountExportRequested"), "accounts/auth/export");
	assert.equal(home("core/auth/export/AccountExport"), "accounts/auth/export");
	assert.equal(home("integration/core/spi/ProviderPersonLookup"), "connections/spi");
	assert.throws(() => plan(new Map([[`${java}unknown/Thing.java`, ""]])), /unmapped path/u);
	assert.throws(
		() => plan(new Map([["server/application/src/other/java/Thing.java", ""]])),
		/unmapped Java path/u,
	);
});

void test("a class keeps its place once it has an owner, so a second move finds nothing", () => {
	for (const file of [
		"core/auth/User",
		"accounts/core/auth/User",
		"integration/core/spi/IdentityProviderLookup",
		"practices/review/PracticeTrialService",
		"core/web/Csv",
	]) {
		const last = placed("java", `${file}.java`);
		assert.equal(placed("java", last), last, file);
	}
});

void test("a frozen migration class keeps its package and its users keep its name", () => {
	const change = "server/application/src/migrations/java/de/tum/cit/aet/hephaestus/core/database/";
	const file = `${change}ExampleChange.java`;
	const source = `package ${root}.core.database;\n\nclass ExampleChange {}\n`;
	const user = `${tests}core/database/ExampleChangeTest.java`;
	const files = new Map([
		[file, source],
		[user, `package ${root}.core.database;\n\nclass ExampleChangeTest { ExampleChange change; }\n`],
	]);
	const after = moved(files);
	assert.equal(after.get(file), source);
	assert.match(
		[...after].find(([name]) => name.endsWith("/ExampleChangeTest.java"))?.[1] ?? "",
		/^import de\.tum\.cit\.aet\.hephaestus\.core\.database\.ExampleChange;$/mu,
	);
});

void test("a split moves each type to its own owner and the plan is stable across discovery order", () => {
	const reversed = plan(new Map([...before].toReversed()));
	assert.deepEqual(reversed.paths, move.paths);
	assert.deepEqual(reversed.names.edits, move.names.edits);
	assert.equal(
		move.paths.get(`${java}core/authority/spi/AuthorityGenerations.java`),
		`${java}workspaces/authority/spi/AuthorityGenerations.java`,
	);
	assert.equal(
		move.paths.get(`${java}core/authority/spi/AccountGenerations.java`),
		`${java}accounts/authority/spi/AccountGenerations.java`,
	);
	assert.throws(
		() => plan(new Map([...before, [`${java}accounts/Person.java`, ""] as const])),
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
	after.delete(`${java}workspace/package-info.java`);
	after.set(`${java}workspaces/package-info.java`, "@Deprecated\npackage wrong;");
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
	const report = inventory(files, plan(files));
	assert.ok(report.registry.changes.some((line) => line.startsWith("event_type\t")));
	assert.ok(report.blocked.some((line) => line.includes("x.xml")));
	assert.deepEqual(inventory(before, move).blocked, []);
});

const moduleFile = `${java}workspace/package-info.java`;
const movedModule = `${java}workspaces/package-info.java`;
const dependency = '    "core::authority-spi",\n';
const splitMetadata = new Map([
	...before,
	[`${java}core/package-info.java`, `@ApplicationModule\npackage ${root}.core;\n`] as const,
	[
		`${java}core/authority/spi/AuthorityGenerations.java`,
		`package ${root}.core.authority.spi;\n\npublic interface AuthorityGenerations {}\n`,
	] as const,
	[
		`${java}core/authority/spi/package-info.java`,
		`@NamedInterface("authority-spi")\npackage ${root}.core.authority.spi;\n`,
	] as const,
	[
		moduleFile,
		`@ApplicationModule(allowedDependencies = {\n${dependency}    "account",\n})\npackage ${root}.workspace;\n`,
	] as const,
]);

void test("removing an unused dependency removes only its line and leaves no spaces", () => {
	const planned = plan(splitMetadata);
	const after = moved(splitMetadata);
	const clean = (splitMetadata.get(moduleFile) ?? "")
		.replace(dependency, "")
		.replace('"account"', '"accounts"')
		.replace(".workspace;", ".workspaces;");
	assert.equal(after.get(movedModule), clean);
	const check = () => prove(splitMetadata, after, planned);
	assert.match(
		check()
			.remainder.filter((line) => line.includes(movedModule))
			.join(""),
		/^review /u,
	);
	after.set(movedModule, clean.replace('    "accounts",', '    \n    "accounts",'));
	assert.equal(check().ok, false);
});

void test("the move changes a complete and a split package, their consumers and their patterns", () => {
	const after = moved(splitMetadata);
	assert.match(after.get(`${java}workspaces/People.java`) ?? "", /accounts\.Person/u);
	assert.match(after.get(`${tests}architecture/Guard.java`) ?? "", /\.\.accounts\.\./u);
	const split = `${java}accounts/authority/spi/AccountGenerations.java`;
	const source = after.get(split) ?? "";
	assert.match(source, /^import .*workspaces\.authority\.spi\.AuthorityGenerations;$/mu);
	after.set(split, source.replace(/^import .*AuthorityGenerations;\n/mu, ""));
	assert.equal(prove(splitMetadata, after, plan(splitMetadata)).ok, false);
});

void test("a class imports each sibling that leaves its package, and no class that only prose names", () => {
	const job = `${java}agent/job/`;
	const after = moved(
		new Map([
			[
				`${job}Job.java`,
				`package ${root}.agent.job;\n\nimport java.util.Set;\n\n/** Unlike Relay, a Job is checked. */\nclass Job { AgentProperties props; Set<String> scopes; Step step; }\n`,
			],
			[
				`${job}AgentProperties.java`,
				`package ${root}.agent.job;\n\n/** {@link Job} */\npublic class AgentProperties { String name = "Step"; }\n`,
			],
			[`${job}Relay.java`, `package ${root}.agent.job;\n\nclass Relay {}\n`],
			[`${job}Step.java`, `package ${root}.agent.job;\n\nclass Step {}\n`],
		]),
	);
	assert.equal(
		after.get(`${java}reviews/job/Job.java`),
		`package ${root}.reviews.job;\n\nimport ${root}.agentruns.job.AgentProperties;\nimport java.util.Set;\n\n/** Unlike Relay, a Job is checked. */\nclass Job { AgentProperties props; Set<String> scopes; Step step; }\n`,
	);
	assert.equal(
		after.get(`${java}agentruns/job/AgentProperties.java`),
		`package ${root}.agentruns.job;\n\nimport ${root}.reviews.job.Job;\n\n/** {@link Job} */\npublic class AgentProperties { String name = "Step"; }\n`,
	);
});

void test("an import of a class that ends in the same package disappears, and only that one", () => {
	const csv = `${java}core/web/Csv.java`;
	const properties = `${java}config/ApplicationProperties.java`;
	const body = "class Csv { ApplicationProperties properties; Row row; }\n";
	const files = new Map([
		[
			csv,
			`package ${root}.core.web;\n\nimport ${root}.config.ApplicationProperties;\nimport ${root}.config.ApplicationProperties.Row;\n\n${body}`,
		],
		[
			properties,
			`package ${root}.config;\n\npublic class ApplicationProperties { public record Row() {} }\n`,
		],
	]);
	const target = `${java}platform/web/Csv.java`;
	const after = moved(files);
	assert.equal(
		after.get(target),
		`package ${root}.platform.web;\n\nimport ${root}.platform.web.ApplicationProperties.Row;\n\n${body}`,
	);
	const kept = `import ${root}.platform.web.ApplicationProperties;\n`;
	for (const header of [
		`${kept}import ${root}.platform.web.ApplicationProperties.Row;\n\n`,
		"",
		`import ${root}.platform.web.Other;\nimport ${root}.platform.web.ApplicationProperties.Row;\n\n`,
	]) {
		after.set(target, `package ${root}.platform.web;\n\n${header}${body}`);
		assert.equal(prove(files, after, plan(files)).ok, false, header);
	}
});

void test("two descriptions that meet leave one, and the proof names the dropped one", () => {
	const described = (pkg: string, text: string) =>
		[
			`${java}${pkg.replaceAll(".", "/")}/package-info.java`,
			`/** ${text} */\n@org.jspecify.annotations.NullMarked\npackage ${root}.${pkg};\n`,
		] as const;
	const files = new Map<string, string>([
		described("core.web", "Web."),
		[`${java}core/web/Csv.java`, `package ${root}.core.web;\n\nclass Csv {}\n`] as const,
		described("platform.web", "Platform."),
		[`${java}platform/web/Kept.java`, `package ${root}.platform.web;\n\nclass Kept {}\n`] as const,
	]);
	const planned = plan(files);
	const info = `${java}platform/web/package-info.java`;
	assert.deepEqual([...planned.dropped], [[`${java}core/web/package-info.java`, info]]);
	const after = moved(files);
	assert.equal(after.get(info), files.get(info));
	assert.match(prove(files, after, planned).remainder.join("\n"), /dropped for .*Web\./su);
	after.set(info, described("platform.web", "Web.")[1]);
	assert.equal(prove(files, after, planned).ok, false);
});

void test("the move keeps a nested and a static import of a moved class and repeats without a change", () => {
	const guard = `${tests}architecture/Guard.java`;
	const files = new Map([
		[
			`${java}account/Person.java`,
			`package ${root}.account;\n\npublic class Person { public record Row() { public static final int SIZE = 1; } }\n`,
		],
		[
			guard,
			`package ${root}.architecture;\n\nimport static ${root}.account.Person.Row.SIZE;\n\nimport ${root}.account.Person.Row;\n\nclass Guard { Row row; int size = SIZE; }\n`,
		],
	]);
	const planned = plan(files);
	const after = moved(files);
	assert.equal(after.get(guard), (files.get(guard) ?? "").replaceAll(".account.", ".accounts."));
	assert.deepEqual(rewrite(after, plan(after)), after);
	after.set(
		guard,
		(after.get(guard) ?? "").replace(
			"import static",
			`import ${root}.reviews.Person;\nimport static`,
		),
	);
	assert.equal(prove(files, after, planned).ok, false);
});

const authInfo = `${java}core/auth/package-info.java`;
const auth = `${root}.core.auth`;
const links = `/**
 * See {@link
 * ${auth}.provider.LoginProvider} and {@link ${auth}.domain.Account Account}.
 * {@linkplain ${auth}.domain.Account.State#valueOf(java.lang.String) state}
 * {@link ${auth}.audit.AuthEvent AuthEvent} and {@code ${auth}.domain.Account}.
 */
`;

void test("package links follow moved types and the proof refuses a stale target", () => {
	const files = new Map([[authInfo, `${links}package ${auth};\n`]]);
	for (const type of ["provider.LoginProvider", "domain.Account", "audit.AuthEvent"]) {
		const file = `${java}core/auth/${type.replace(".", "/")}.java`;
		files.set(file, `package ${packageName(file)};\npublic class ${type.split(".")[1] ?? ""} {}\n`);
	}
	const info = `${java}accounts/auth/package-info.java`;
	const after = moved(files);
	const expected = (files.get(authInfo) ?? "").replaceAll(auth, `${root}.accounts.auth`);
	assert.equal(after.get(info), expected);
	after.set(
		info,
		expected.replace(`{@link ${root}.accounts.auth.domain`, `{@link ${root}.core.auth.domain`),
	);
	assert.equal(prove(files, after, plan(files)).ok, false);
});

void test("only the link target changes in Java source", () => {
	const member = `{@link\r\n     * ${auth}.spi.AccountDirectory#DEFAULT_TIME_ZONE}`;
	const example = `/** ${member} */`;
	const source = `// ${member}\nString example = """\n${example}\n""";\n`;
	const types = new Map([
		[`${auth}.spi.AccountDirectory`, `${root}.accounts.auth.spi.AccountDirectory`],
	]);
	assert.equal(
		javadocLinks(source + example, types),
		source + example.replace(auth, `${root}.accounts.auth`),
	);
});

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
	const planned = plan(inputs);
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
	const missing = plan(before);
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

const externalFiles = new Map([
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
void test("the move updates external files and rejects names with no single safe destination", () => {
	const planned = plan(externalFiles);
	assert.deepEqual(inventory(externalFiles, planned).blocked, []);
	assert.equal(planned.external.length, 4);
	const after = moved(externalFiles);
	for (const file of planned.external) {
		assert.match(after.get(file) ?? "", /hephaestus[./](?:accounts|operations)\b/u, file);
	}
	const job = after.get(`${java}reviews/job/Job.java`) ?? "";
	assert.match(job, /import .*agentruns\.job\.AgentProperties;/u);
	for (const body of [
		'@EntityScan("de.tum.cit.aet.hephaestus.core.authority.spi")',
		"registry.counter(Person.class.getName())",
		"@SchedulerLock(name = Person.class.getName())",
	]) {
		const files = new Map([...before, [`${java}workspace/Risk.java`, body] as const]);
		assert.ok(inventory(files, plan(files)).blocked.length > 0, body);
	}
});

void test("the usage counts and the start of the review history move from each previous home", () => {
	for (const pkg of ["practices/usage", "operations/practices/usage", "operations/usage"]) {
		assert.equal(home(`${pkg}/UsageReleaseRepository`), "reviews/adapter");
		assert.equal(home(`${pkg}/UsageCount`), "operations/usage/spi");
		assert.equal(home(`${pkg}/UsageReleaser`), "operations/usage");
	}
	assert.equal(home("reviews/spi/ReviewHistoryStart"), "operations/settings/spi");
	assert.equal(home("reviews/spi/ResultOutcome"), "reviews/spi");
});

void test("ports of the former core and of product feedback have one owner each", () => {
	for (const [pkg, target] of [
		["core/instance", "workspaces/instance"],
		["core/image", "platform/image"],
		["agentruns/image", "platform/image"],
		["core/egress", "connections/egress"],
		["agent/proxy/drafting", "aimodels/proxy/drafting"],
		["notification/reports", "delivery/notification/reports"],
		["agent/productfeedback", "aimodels/productfeedback"],
		["agent/productfeedback/drafting", "aimodels/productfeedback/drafting"],
		["productfeedback", "operations/productfeedback"],
	] as const) {
		assert.equal(home(`${pkg}/Port`), target);
	}
});

void test("telemetry and evaluation move directly from both previous homes", () => {
	for (const owner of ["core", "operations"]) {
		for (const [pkg, recorder, dtos] of [
			["browserfaults", "BrowserFaultRecorder", "BrowserFaultsDTOs"],
			["webvitals", "WebVitalsMetrics", "WebVitalsDTOs"],
		] as const) {
			const from = `${owner}/${pkg}`;
			assert.equal(home(`${from}/${recorder}`), "platform/telemetry");
			assert.equal(home(`${from}/${dtos}`), "platform/telemetry");
			assert.equal(home(`${from}/${recorder}Test`, "test"), "platform/telemetry");
		}
		for (const type of ["EvaluationObserver", "EvaluationProperties", "EvaluationSnapshot"]) {
			assert.equal(home(`${owner}/evaluation/${type}`), "platform/evaluation");
		}
		assert.equal(
			home(`${owner}/browserfaults/BrowserFaultsController`),
			"operations/browserfaults",
		);
		assert.equal(home(`${owner}/webvitals/WebVitalsController`), "operations/webvitals");
		assert.equal(home(`${owner}/evaluation/EvaluationController`), "operations/evaluation");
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
	const full = plan(files);
	assert.equal(full.paths.size, 2);
	assert.equal(full.create.size, 2);
	const projected = new Map(full.create);
	for (const [file, source] of files) {
		projected.set(full.paths.get(file) ?? file, source);
	}
	assert.equal(plan(projected).paths.size, 0);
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
	assert.equal(plan(metadata).modules.get("account::api"), "accounts::api");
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
		const p = plan(files);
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
			`https://github.com/hephaestus-build/Hephaestus/tree/main/${java}core/authority/spi`,
		],
	] as const) {
		const files = new Map([...before, [file, line] as const]);
		assert.ok(inventory(files, plan(files)).blocked.length > 0, line);
	}
});

void test("the name of a nested class in test data follows its class", () => {
	const guard = `${tests}platform/persistence/StoredMigrationTest.java`;
	const event = "connections.events.ConnectionLifecycleEvent";
	const after = moved(
		new Map([
			[
				`${java}${event.replaceAll(".", "/")}.java`,
				`package ${root}.connections.events;\n\npublic interface ConnectionLifecycleEvent {}\n`,
			],
			[
				guard,
				`package ${root}.platform.persistence;\n\nclass StoredMigrationTest { String id = "on(" + "${root}.${event}$Activated)"; }\n`,
			],
		]),
	);
	assert.match(
		after.get(guard) ?? "",
		/connections\.connection\.ConnectionLifecycleEvent\$Activated\)/u,
	);
});

void test("proof refuses an unchanged qualified use when its target moved", () => {
	const file = `${java}workspace/Usage.java`;
	const target = `${java}workspaces/Usage.java`;
	const source = `package ${root}.workspace;\nclass Usage { ${root}.account.Person user; }\n`;
	const input = new Map([
		[file, source],
		[`${java}account/Person.java`, `package ${root}.account;\nclass Person {}\n`],
	]);
	const unchanged = source.replace(".workspace;", ".workspaces;");
	const planned = plan(input);
	const after = new Map([
		...planned.create,
		[target, unchanged] as const,
		[`${java}accounts/Person.java`, `package ${root}.accounts;\nclass Person {}\n`] as const,
	]);
	assert.equal(prove(input, after, planned).ok, false);
	after.set(target, unchanged.replace(".account.Person", ".accounts.Person"));
	assert.equal(prove(input, after, planned).ok, true);
});
