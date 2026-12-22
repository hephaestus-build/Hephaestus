import assert from "node:assert/strict";
import { test } from "node:test";

import {
	architectureLiteral,
	architectureReference,
	referenceExpression,
} from "./verticals/architecture.ts";
import { main, packageName, plan, root, testRoot } from "./verticals/plan.ts";
import { prove } from "./verticals/proof.ts";
import type { Names } from "./verticals/references.ts";

function names(moves: Record<string, string>, ...kept: string[]): Names {
	return {
		root,
		types: new Map(Object.entries(moves).map(([from, to]) => [`${root}.${from}`, `${root}.${to}`])),
		unchanged: new Set(kept.map((name) => `${root}.${name}`)),
		paths: new Map(),
		modules: new Map([
			["agent", "agentruns"],
			["workspace", "workspaces"],
		]),
	};
}

function literal(file: string, source: string, text: string, move: Names) {
	const changes = new Map<string, string>();
	const blocked: string[] = [];
	const handled = architectureLiteral(
		`architecture/${file}.java`,
		source,
		text,
		source.indexOf(text),
		move,
		(_surface, _file, name, from, to) => {
			if (from === undefined || to === undefined) {
				blocked.push(name);
			} else {
				changes.set(from, to);
			}
		},
	);
	assert.ok(handled);
	let result = source;
	for (const [from, to] of changes) {
		if (from !== to) {
			if (!/^"[\w.]+"$/u.test(from)) {
				assert.equal(referenceExpression.exec(from)?.[0], from);
			}
			result = result.replaceAll(from, to);
		}
	}
	return { result, blocked };
}

function workPattern(moves: Record<string, string>) {
	const move = names(moves, "work.item.Item", "accounts.Account");
	const source = 'BASE_PACKAGE + ".work.."';
	return architectureReference("Guard.java", source, '".work.."', 15, `${root}.work`, move)?.to;
}

void test("a pattern stays as it is when its classes only change folders below it", () => {
	assert.equal(workPattern({ "work.framework.Registry": "work.registry.Registry" }), '".work.."');
	assert.equal(workPattern({ "work.job.Run": "agentruns.Run" }), '".[agentruns..|work..]"');
});

void test("a module rename and a split preserve agent and job package membership", () => {
	const move = names({
		"agent.job.Settings": "agentruns.job.Settings",
		"agent.job.Run": "reviews.agent.job.Run",
	});
	const pattern = '".agent.job.."';
	const source = `BASE_PACKAGE + ${pattern}`;
	const project = () =>
		architectureReference(
			"Guard.java",
			source,
			pattern,
			source.indexOf(pattern),
			`${root}.agent.job`,
			move,
		);
	assert.equal(project()?.to, '".[agentruns.job|reviews.agent.job].."');
	assert.equal(
		architectureReference("Guard.java", '"..agent.."', '"..agent.."', 0, `${root}.agent`, move)?.to,
		`"[..agent..|${root}.agentruns..]"`,
	);
	const overlap = names(
		{ "agent.job.Settings": "agentruns.job.Settings", "agent.job.Run": "reviews.agent.job.Run" },
		"agentruns.job.Foreign",
	);
	assert.equal(
		architectureReference(
			"Guard.java",
			source,
			pattern,
			source.indexOf(pattern),
			`${root}.agent.job`,
			overlap,
		),
		undefined,
	);
});

void test("workspace matches the renamed root and its adapters without granting an exemption to projects", () => {
	const move = names(
		{
			"workspace.Workspace": "workspaces.Workspace",
			"workspace.adapter.Port": "workspaces.adapter.Port",
			"project.Project": "workspaces.project.Project",
		},
		"workspace.context.Tenant",
		"integration.scm.workspace.Change",
	);
	const wildcard = '"..workspace.."';
	assert.equal(
		architectureReference("Guard.java", wildcard, wildcard, 0, `${root}.workspace`, move)?.to,
		`"[..workspace..|${root}.workspaces|${root}.workspaces.adapter..]"`,
	);
});

const projectAgent = (text: string, move: Names, before = "") =>
	architectureReference("Guard.java", before + text, text, before.length, `${root}.agent`, move);

void test("a renamed package keeps its own classes when others arrive and some leave for another owner", () => {
	const moves = {
		"agent.Job": "agentruns.Job",
		"agent.sandbox.Pod": "agentruns.sandbox.Pod",
		"agent.handler.Seal": "reviews.agent.handler.Seal",
		"practices.spi.Custody": "agentruns.practices.spi.Custody",
		"practices.spi.Result": "reviews.practices.spi.Result",
	};
	const move = names(moves);
	assert.equal(
		projectAgent('".agent.."', move, "BASE_PACKAGE + ")?.to,
		'".[agentruns|agentruns.sandbox..|reviews.agent..]"',
	);
	assert.equal(
		projectAgent(`"${root}.agent.."`, move)?.to,
		`"${root}.[agentruns|agentruns.sandbox..|reviews.agent..]"`,
	);
	assert.equal(
		projectAgent('"..agent.."', move)?.to,
		`"[..agent..|${root}.agentruns|${root}.agentruns.sandbox..]"`,
	);
	// No pattern can separate two classes of one package.
	const mixed = names({ ...moves, "practices.spi.Run": "agentruns.sandbox.Run" });
	for (const text of ['"..agent.."', `"${root}.agent.."`]) {
		assert.equal(projectAgent(text, mixed), undefined, text);
	}
	// A package that only gains owner prefixes keeps the pattern for exactly that package.
	const handlers = names({
		"agent.handler.Seal": "reviews.agent.handler.Seal",
		"agent.handler.Draft": "mentor.agent.handler.Draft",
	});
	const exact = '"..agent.handler"';
	assert.equal(
		architectureReference("Guard.java", exact, exact, 0, `${root}.agent.handler`, handlers)?.to,
		exact,
	);
});

void test("the composer constant follows its package only while no departing class is named", () => {
	const text = '".agent.composer."';
	const source = `String COMPOSER = BASE_PACKAGE + ${text}; named(type, COMPOSER, Set.of("WorkPlaceComposer"));`;
	const move = names({
		"agent.composer.WorkPlaceComposer": "mentor.composer.WorkPlaceComposer",
		"agent.composer.CompositionStop": "reviews.composer.CompositionStop",
	});
	const check = (input: string) => literal("WorkPlaceComposerBoundaryArchTest", input, text, move);
	assert.deepEqual(check(source).blocked, []);
	assert.match(check(source).result, /"\.mentor\.composer\."/u);
	assert.equal(check(`${source} use("CompositionStop");`).blocked.length, 1);
});

void test("the plan projects the alternatives of the first move and keeps operations in scope", () => {
	const move = names(
		{ "agent.Job": "agentruns.Job", "agent.other.Job": "reviews.agent.other.Job" },
		"operations.agent.Reader",
	);
	const text = '".[agent|operations.agent].."';
	assert.equal(
		literal("PracticeReviewModuleBoundaryTest", `BASE_PACKAGE + ${text}`, text, move).result,
		'BASE_PACKAGE + ".[agentruns|operations.agent|reviews.agent].."',
	);
});

void test("a constant that names two classes follows each one and rejects unknown uses", () => {
	const text = '".practices.spi."';
	const source = `private static final String PRACTICES_SPI = BASE_PACKAGE + ${text}; use(PRACTICES_SPI + "Store"); use(PRACTICES_SPI + "Port");`;
	const move = names({
		"practices.spi.Store": "mentor.practices.spi.Store",
		"practices.spi.Port": "delivery.practices.spi.Port",
	});
	const check = (input: string) => literal("WorkPlaceComposerBoundaryArchTest", input, text, move);
	const { result, blocked } = check(source);
	assert.deepEqual(blocked, []);
	assert.match(result, /\.mentor\.practices\.spi\./u);
	assert.match(result, /\.delivery\.practices\.spi\./u);
	assert.equal(check(`${source} use(PRACTICES_SPI);`).blocked.length, 1);
});

void test("the adapter exception follows chat without admitting a relocated kernel", () => {
	const source =
		'not(resideInAPackage(INTEGRATION + "..")).or(resideInAnyPackage(INTEGRATION, INTEGRATION + ".core..", INTEGRATION + ".identity.."))';
	const text = '".core.."';
	const moves = {
		"integration.chat.Entry": "work.integration.chat.Entry",
		"integration.core.Kernel": "work.integration.core.Kernel",
	};
	const project = (move: Names) =>
		architectureReference(
			"/ExternalVendorImportAllowlistTest.java",
			source,
			text,
			source.indexOf(text),
			`${root}.core`,
			move,
		);
	const edit = project(names(moves, "integration.slack.Adapter"));
	assert.equal(edit?.from, 'INTEGRATION + ".."');
	assert.equal(edit.to, `"[${root}.integration|${root}.work.integration.chat].."`);
	assert.equal(project(names(moves, "work.integration.chat.Foreign")), undefined);
	assert.equal(
		project(names({ "integration.slack.Adapter": "work.integration.slack.Adapter" })),
		undefined,
	);
});

void test("the Mentor grant excludes incoming branches, even if they contain delivery callers", () => {
	const text = '".mentor."';
	const source = `private static final String MENTOR = BASE_PACKAGE + ${text}; return (origin.getPackageName() + ".").startsWith(prefix);`;
	const moves = { "practices.feedback.Writer": "mentor.practices.feedback.Writer" };
	const project = (move: Names) => literal("WorkPlaceComposerBoundaryArchTest", source, text, move);
	const result = project(names(moves, "mentor.runtime.Call"));
	assert.deepEqual(result.blocked, []);
	assert.match(
		result.result,
		/!prefix\.equals\(MENTOR\) \|\| \(!\(origin\.getPackageName\(\) \+ "\."\)\.startsWith\(MENTOR \+ "practices\."\)/u,
	);
	assert.equal(project(names(moves, "mentor.practices.Call")).blocked.length, 1);
	assert.equal(project(names({ "practices.Writer": "mentor.Writer" })).blocked.length, 1);
});

void test("the delivery grant covers both destinations only while neither contains an unrelated class", () => {
	const text = '".practices.feedback."';
	const source = `private static final String DELIVERY = BASE_PACKAGE + ${text}; use(DELIVERY + "Queue", Set.of(DELIVERY, MENTOR));`;
	const moves = {
		"practices.feedback.Queue": "delivery.practices.feedback.Queue",
		"practices.feedback.Store": "mentor.practices.feedback.Store",
	};
	const project = (move: Names) => literal("WorkPlaceComposerBoundaryArchTest", source, text, move);
	const result = project(names(moves));
	assert.deepEqual(result.blocked, []);
	assert.equal(
		result.result,
		'private static final String DELIVERY = BASE_PACKAGE + ".delivery.practices.feedback."; use(DELIVERY + "Queue", Set.of(DELIVERY, BASE_PACKAGE + ".mentor.practices.feedback.", MENTOR));',
	);
	assert.equal(project(names(moves, "mentor.practices.feedback.Foreign")).blocked.length, 1);
});

void test("a remaining move keeps previous conversation matches and nested workspace adapters", () => {
	const move = names(
		{
			"conversation.Service": "mentor.conversation.Service",
			"workspace.adapter.Port": "workspaces.adapter.Port",
		},
		"operations.conversation.Support",
		"integration.scm.workspace.adapter.Provider",
	);
	const project = (text: string) =>
		literal("ModuleBoundaryTest", `resideInAPackage(${text})`, text, move);
	assert.equal(project('"..conversation.."').result, 'resideInAPackage("..conversation..")');
	assert.equal(
		project('"..workspace.adapter.."').result,
		`resideInAPackage("[..workspace.adapter..|${root}.workspaces.adapter..]")`,
	);
});

void test("Spring test assignments and sets follow exact relative classes, including nested tests", () => {
	const file = `${testRoot}architecture/SpringTestContextArchitectureTest.java`;
	const goal = "account.PersonalGoalIntegrationTest";
	const session = "core.auth.clientsession.ClientSessionIntegrationTest";
	const body = `package ${root}.architecture;
class SpringTestContextArchitectureTest {
 Object assignments = Map.ofEntries(assignment("${goal}", "personal-goal-export-race"),
   assignment(
       "${session}", "dev-login"));
 Object tests = names("${goal}", "${session}$Nested", "workspace.OtherTest");
 String reason = "Check ${goal}";
}`;
	const goalFile = `${testRoot}account/PersonalGoalIntegrationTest.java`;
	const sessionFile = `${testRoot}core/auth/clientsession/ClientSessionIntegrationTest.java`;
	const files = new Map([
		[file, body],
		[goalFile, `package ${root}.account;\nclass PersonalGoalIntegrationTest {}\n`],
		[
			sessionFile,
			`package ${root}.core.auth.clientsession;\nclass ClientSessionIntegrationTest { class Nested {} }\n`,
		],
		[`${testRoot}workspace/OtherTest.java`, `package ${root}.workspace;\nclass OtherTest {}\n`],
	]);
	const move = plan(files);
	assert.deepEqual(move.names.blocked, []);
	const updated = body
		.replaceAll(`"${goal}"`, '"accounts.PersonalGoalIntegrationTest"')
		.replaceAll(`"${session}`, `"${session.replace("core.auth", "accounts.auth")}`)
		.replace('"workspace.OtherTest"', '"workspaces.OtherTest"');
	const after = new Map(files).set(file, updated);
	for (const [from, to] of move.paths) {
		const source = files.get(from);
		assert.ok(source !== undefined);
		after.delete(from);
		after.set(to, source.replace(/^package .*;/u, `package ${packageName(to)};`));
	}
	assert.ok(prove(files, after, move).ok);
	for (const invalid of [
		body,
		updated.replace("dev-login", "other"),
		updated.replace("$Nested", "$Other"),
		updated.replace("Check ", "Check accounts."),
	]) {
		assert.equal(prove(files, after.set(file, invalid), move).ok, false);
	}
	assert.ok(
		plan(files.set(file, body.replace(goal, "account.MissingTest"))).names.blocked.length > 0,
	);
});

void test("the repair inventory moves exact relative listener and source methods and preserves the method name", () => {
	const file = `${testRoot}architecture/AfterCommitRepairArchTest.java`;
	const listener = "core.auth.webauthn.PasskeySecurityEvents.success";
	const repair = "productfeedback.DestinationService.keepPrivateRepositoryOutOfWorkspaces";
	const body = `package ${root}.architecture;
class AfterCommitRepairArchTest {
 Object repairs = Map.entry("${listener}", new Repair("${repair}"));
 String comment = "Check ${listener}";
}`;
	const files = new Map([
		[file, body],
		[
			`${main}core/auth/webauthn/PasskeySecurityEvents.java`,
			`package ${root}.core.auth.webauthn;\nclass PasskeySecurityEvents {}\n`,
		],
		[
			`${main}productfeedback/DestinationService.java`,
			`package ${root}.productfeedback;\nclass DestinationService {}\n`,
		],
	]);
	const move = plan(files);
	assert.deepEqual(move.names.blocked, []);
	const after = new Map([...files, ...move.create]);
	for (const [from, to] of move.paths) {
		const source = files.get(from);
		assert.ok(source !== undefined);
		after.delete(from);
		after.set(to, source.replace(packageName(from), packageName(to)));
	}
	const updated = body
		.replace(`"${listener}"`, `"${listener.replace("core.auth", "accounts.auth")}"`)
		.replace(`"${repair}"`, `"operations.${repair}"`);
	after.set(file, updated);
	assert.ok(prove(files, after, move).ok);
	for (const invalid of [
		body,
		updated.replace("success", "failure"),
		updated.replace("operations.", ""),
		updated.replace("Check ", "Check accounts."),
	]) {
		after.set(file, invalid);
		assert.equal(prove(files, after, move).ok, false);
	}
});
