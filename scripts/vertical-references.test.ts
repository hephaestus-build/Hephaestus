import assert from "node:assert/strict";
import { test } from "node:test";

import { main, packageName, root, type Sources, testRoot, typeName } from "./verticals/plan.ts";
import { externalNames, referenceExpression } from "./verticals/references.ts";

// Exercise the reference pass independently of a particular ownership map.
function inventory(files: Sources, paths: Sources) {
	const unchanged = new Set([...files.keys()].filter((file) => !paths.has(file)).map(typeName));
	const types = new Map([...paths].map(([from, to]) => [typeName(from), typeName(to)]));
	const create = new Map(
		[...paths.values()].map((file) => [
			`${file.slice(0, file.lastIndexOf("/"))}/package-info.java`,
			`@org.jspecify.annotations.NullMarked\npackage ${packageName(file)};\n`,
		]),
	);
	const names = externalNames(files, { root, types, paths, unchanged, create, modules: new Map() });
	return { ...names, create };
}

const moved = `${main}core/auth/spi/Query.java`;
const kept = `${main}core/auth/spi/Audit.java`;
const auth = new Map([[moved, `${main}accounts/core/auth/spi/Query.java`]]);
const metadata = `${main}accounts/core/auth/spi/package-info.java`;
const caller = `${main}integration/package-info.java`;
const nested = `${main}integration/scm/package-info.java`;
const declaration = '@ApplicationModule(allowedDependencies = {"core::auth-spi",})';
const fixtures = new Map([
	[moved, "public interface Query {}"],
	[kept, "public interface Audit {}"],
	[`${main}core/auth/spi/package-info.java`, '@NamedInterface("auth-spi")'],
	[`${main}core/package-info.java`, "@ApplicationModule"],
	[caller, declaration],
	[nested, declaration],
	[
		`${main}integration/Reader.java`,
		`import ${root}.core.auth.spi.Query; class Reader { Query port; }`,
	],
	[
		`${main}integration/scm/Writer.java`,
		`import ${root}.core.auth.spi.Query; class Writer { ${root}.core.auth.spi.Audit port; } // Query`,
	],
	[
		`${testRoot}integration/Fixture.java`,
		`import ${root}.core.auth.spi.Audit; class Fixture { Audit port; }`,
	],
]);

void test("split permissions follow the deepest production module and ignore test, comment and unused imports", () => {
	const result = inventory(fixtures, auth);
	assert.deepEqual(result.blocked, []);
	assert.equal(result.edits.get(caller)?.get('"core::auth-spi"'), '"accounts::auth-spi"');
	assert.equal(result.edits.has(nested), false);
	assert.match(result.create.get(metadata) ?? "", /NamedInterface\("auth-spi"\).*NullMarked/su);
	assert.deepEqual(inventory(new Map([...fixtures].toReversed()), auth), result);
});

void test("a consumer can require both halves or neither", () => {
	const files = new Map([
		...fixtures,
		[
			`${main}integration/Reader.java`,
			`import static ${root}.core.auth.spi.Audit.write;
import ${root}.core.auth.spi.Query.Row;
class Reader { Row row; void record(){write();} }`,
		] as const,
	]);
	files.delete(`${main}integration/scm/Writer.java`);
	const result = inventory(files, auth);
	assert.deepEqual(result.blocked, []);
	assert.equal(
		result.edits.get(caller)?.get('"core::auth-spi"'),
		'"accounts::auth-spi", "core::auth-spi"',
	);
	assert.equal(result.edits.get(nested)?.get('"core::auth-spi",'), "");
	files.set(
		`${main}integration/Reader.java`,
		`import ${root}.core.auth.spi.*;\nclass Ambiguous {}`,
	);
	assert.match(inventory(files, auth).blocked.join("\n"), /wildcard/u);
});

void test("the split integration contract cannot merge into a different SPI with the same destination name", () => {
	const api = `${main}integration/core/spi/Lookup.java`;
	const kind = `${main}integration/core/connection/Kind.java`;
	const user = `${main}agent/package-info.java`;
	const files = new Map([
		[api, "public interface Lookup {}"],
		[kind, '@NamedInterface("spi") public enum Kind {}'],
		[`${main}integration/core/spi/package-info.java`, '@NamedInterface("spi")'],
		[`${main}integration/core/spi/Stay.java`, "public interface Stay {}"],
		[`${main}integration/core/package-info.java`, "@ApplicationModule"],
		[`${main}accounts/spi/package-info.java`, '@NamedInterface("spi")'],
		[`${main}accounts/spi/Goals.java`, "public interface Goals {}"],
		[user, '@ApplicationModule(allowedDependencies = {"integration.core::spi"})'],
		[`${main}agent/User.java`, `class User { ${root}.integration.core.spi.Lookup lookup; }`],
	]);
	const paths = new Map([
		[api, `${main}accounts/integration/core/spi/Lookup.java`],
		[kind, `${main}accounts/integration/core/connection/Kind.java`],
	]);
	const result = inventory(files, paths);
	assert.deepEqual(result.blocked, []);
	assert.equal(
		result.edits.get(user)?.get('"integration.core::spi"'),
		'"accounts::integration-core-spi"',
	);
	assert.equal(result.edits.get(kind)?.get('"spi"'), '"integration-core-spi"');
	assert.match([...result.create.values()].join("\n"), /NamedInterface\("integration-core-spi"\)/u);
});

void test("ArchUnit keeps both halves of a split without matching unrelated packages", () => {
	const testFile = `${testRoot}architecture/BoundaryTest.java`;
	const source = `resideInAPackage("..core.."); resideInAPackage(BASE_PACKAGE + ".core.."); resideInAPackage("${root}.core..");`;
	const files = new Map([
		[moved, ""],
		[kept, ""],
		[testFile, source],
	]);
	const result = inventory(files, auth);
	assert.deepEqual(result.blocked, []);
	assert.deepEqual(
		[...(result.edits.get(testFile) ?? [])],
		[
			['".core.."', '".[accounts.core|core].."'],
			[`"${root}.core.."`, `"${root}.[accounts.core|core].."`],
		],
	);
	files.set(`${main}accounts/core/Unrelated.java`, "");
	const narrowed = inventory(files, auth);
	assert.deepEqual(narrowed.blocked, []);
	assert.equal(narrowed.edits.get(testFile)?.get('".core.."'), '".[accounts.core.auth..|core..]"');
	files.set(`${main}accounts/core/auth/spi/Mixed.java`, "");
	assert.ok(inventory(files, auth).blocked.length > 0);
});

void test("a test that extends the architecture base moves its patterns wherever its file is", () => {
	const testFile = `${testRoot}core/auth/BoundaryTest.java`;
	const pattern = `resideInAPackage("${root}.core..")`;
	const edit = (source: string) =>
		inventory(
			new Map([
				[moved, ""],
				[kept, ""],
				[testFile, source],
			]),
			auth,
		).edits.get(testFile);
	const body = `{ Object rule = ${pattern}; }`;
	assert.equal(
		edit(`class BoundaryTest extends HephaestusArchitectureTest ${body}`)?.get(`"${root}.core.."`),
		`"${root}.[accounts.core|core].."`,
	);
	assert.equal(edit(`class BoundaryTest ${body}`), undefined);
});

void test("the inventory lists a bare package name without an edit", () => {
	const testFile = `${testRoot}architecture/ListTest.java`;
	const files = new Map([
		[moved, ""],
		[kept, ""],
		[testFile, 'Set.of("core.auth.spi", "core_auth", "unrelated");'],
	]);
	const result = inventory(files, auth);
	assert.deepEqual(result.blocked, []);
	assert.equal(result.edits.has(testFile), false);
	assert.deepEqual(
		result.entries.filter((line) => line.startsWith("bare package name")),
		[`bare package name core.auth.spi in ${testFile}`],
	);
});

void test("the inventory lists each pattern of a moved package that the plan cannot read", () => {
	const testFile = `${testRoot}architecture/PatternTest.java`;
	for (const text of [
		'".core.auth.(*).."',
		'"..core.auth.*.."',
		'"..[core.auth|agent].."',
		'"core.auth."',
		String.raw`"^de\\\\.tum\\\\.cit\\\\.aet\\\\.hephaestus\\\\.core\\\\.auth\\\\.[a-z]+"`,
	]) {
		const files = new Map([
			[moved, ""],
			[kept, ""],
			[testFile, `slices().matching(BASE_PACKAGE + ${text}); log("core (auth)", "..spi..");`],
		]);
		const result = inventory(files, auth);
		assert.deepEqual(result.blocked, [], text);
		assert.equal(result.edits.has(testFile), false, text);
		assert.deepEqual(
			result.entries.filter((line) => line.includes("package pattern")),
			[`unread package pattern ${text.slice(1, -1)} in ${testFile}`],
		);
	}
});

void test("the inventory lists a pattern whose package receives classes or loses them", () => {
	const testFile = `${testRoot}architecture/PatternTest.java`;
	const listed = (source: string, paths: ReadonlyMap<string, string>) =>
		inventory(
			new Map([
				[moved, ""],
				[kept, ""],
				[`${main}accounts/Account.java`, ""],
				[testFile, source],
			]),
			paths,
		).entries.filter((line) => line.startsWith("package pattern"));
	const name = `in ${testFile}`;
	assert.deepEqual(
		listed(
			`resideOutsideOfPackage(BASE_PACKAGE + ".accounts.."); resideInAPackage("..accounts..");`,
			auth,
		),
		[
			`package pattern (1 gained, 0 lost) ..accounts.. ${name}`,
			`package pattern (1 gained, 0 lost) .accounts.. ${name}`,
		],
	);
	// The last segments stay, so the wildcard still matches exactly the same classes.
	assert.deepEqual(listed(`resideInAPackage("..auth.spi..");`, auth), []);
});

void test("role guards check both prefixes and unknown string comparisons stop the move", () => {
	const testFile = `${testRoot}architecture/RuntimeRoleBoundaryTest.java`;
	const before = `c.getPackageName().startsWith("${root}.core.auth")`;
	const files = new Map([
		[moved, ""],
		[kept, ""],
		[testFile, before],
	]);
	assert.equal(referenceExpression.exec(before)?.[0], before);
	assert.equal(
		inventory(files, auth).edits.get(testFile)?.get(before),
		`c.getPackageName().startsWith("${root}.accounts.core.auth") || ${before}`,
	);
	files.set(testFile, `s.equals("${root}.core.auth")`);
	assert.equal(inventory(files, auth).blocked.length, 1);
});

void test("only the duration fixture with its suffix assertion survives a synthetic class name", () => {
	const file = `${testRoot}core/database/TransactionDurationsTest.java`;
	const name = `${root}.integration.SyncJobService.completeJob`;
	const files = new Map([
		[
			file,
			`assertThat(TransactionDurations.boundary("${name}")).isEqualTo("SyncJobService.completeJob");`,
		],
	]);
	const paths = new Map([
		[`${main}integration/Lookup.java`, `${main}connections/integration/Lookup.java`],
	]);
	assert.deepEqual(inventory(files, paths).blocked, []);
	files.set(file, `writer.put("job", "${name}");`);
	assert.equal(inventory(files, paths).blocked.length, 1);
});

void test("a classpath scan stops if an inline suite leaves its reach", () => {
	const file = `${testRoot}integration/core/conformance/RegisteredRolesIntegrationTest.java`;
	const suite = `${testRoot}integration/slack/Suite.java`;
	const files = new Map([
		[file, `discoverSuites(InlineFeedbackContract.class, "${root}.integration")`],
		[
			`${testRoot}integration/core/conformance/InlineFeedbackContract.java`,
			"interface InlineFeedbackContract {}",
		],
		[suite, "class Suite implements InlineFeedbackContract {}"],
	]);
	const paths = new Map([
		[`${main}integration/Lookup.java`, `${main}connections/integration/Lookup.java`],
	]);
	assert.deepEqual(inventory(files, paths).blocked, []);
	paths.set(suite, `${testRoot}connections/integration/slack/Suite.java`);
	assert.equal(inventory(files, paths).blocked.length, 1);
});

void test("query constructors and enums move while native SQL, formulas and stored data stop", () => {
	const constructor = `${root}.core.auth.spi.Query$Row`;
	const status = `${root}.core.auth.spi.Query.Status.ACTIVE`;
	for (const dir of [main, testRoot]) {
		const file = `${dir}workspace/Lookup.java`;
		const files = new Map([
			[
				file,
				`// A comment with "quotes"\n@Query("""\nSELECT new ${constructor}(x) FROM X x WHERE x.status = ${status}\n""")`,
			],
		]);
		const result = inventory(files, auth);
		assert.deepEqual(result.blocked, []);
		for (const symbol of [constructor, status]) {
			assert.equal(
				result.edits.get(file)?.get(symbol),
				symbol.replace(".core.", ".accounts.core."),
			);
		}
		for (const source of [
			`@Formula("value = ${status}")`,
			`@Query(value="x.status = ${status}", nativeQuery=true)`,
			`@Query("x.status = 'value:${status}'")`,
			`jdbc.execute("UPDATE job SET key = '${constructor}'")`,
			`@Query("SELECT new ${root}.core.auth.spi.Missing(x)")`,
		]) {
			files.set(file, source);
			assert.equal(inventory(files, auth).blocked.length, 1, source);
		}
	}
});

void test("a prefix for exact class references stays only while each referenced class stays", () => {
	const file = `${testRoot}architecture/WorkPlaceComposerBoundaryArchTest.java`;
	const entry = `${main}conversation/Entry.java`;
	const support = `${main}conversation/support/Share.java`;
	const files = new Map([
		[file, 'String CONVERSATION = BASE_PACKAGE + ".conversation."; use(CONVERSATION + "Entry");'],
		[entry, ""],
		[support, ""],
	]);
	const paths = new Map([[support, `${main}operations/conversation/support/Share.java`]]);
	assert.deepEqual(inventory(files, paths).blocked, []);
	files.set(
		file,
		'String CONVERSATION = BASE_PACKAGE + ".conversation."; use(CONVERSATION + "support.Share");',
	);
	assert.equal(inventory(files, paths).blocked.length, 1);
});

void test("a split preserves the mentor guard and its negative controls", () => {
	const file = `${testRoot}architecture/MentorCoreArchTest.java`;
	const guard = "within(type, CONVERSATION)";
	const support = `${main}conversation/support/Share.java`;
	const files = new Map([
		[
			file,
			`String CONVERSATION = BASE_PACKAGE + ".conversation"; return within(type, MENTOR) || ${guard};`,
		],
		[`${main}conversation/Entry.java`, ""],
		[support, ""],
	]);
	const result = inventory(
		files,
		new Map([[support, `${main}operations/conversation/support/Share.java`]]),
	);
	assert.equal(
		result.edits.get(file)?.get(guard),
		`${guard} || within(type, BASE_PACKAGE + ".operations.conversation")`,
	);
	assert.equal(referenceExpression.exec(guard)?.[0], guard);
});

void test("moving identity code leaves the adapter regex negative example under the tested prefix", () => {
	const file = `${testRoot}architecture/EntryPointArchTest.java`;
	const resolver = `${main}integration/identity/Resolver.java`;
	const files = new Map([
		[
			file,
			'assertThat(ADAPTER.matcher(BASE_PACKAGE + ".integration.identity").matches()).isFalse();',
		],
		[resolver, ""],
	]);
	const result = inventory(
		files,
		new Map([[resolver, `${main}connections/integration/identity/Resolver.java`]]),
	);
	assert.deepEqual(result.blocked, []);
	assert.equal(result.edits.has(file), false);
});
