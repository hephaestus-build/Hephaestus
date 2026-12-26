import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdirSync, mkdtempSync, renameSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import {
	addedClasses,
	addedComponentTests,
	addedFaults,
	check,
	FAULTS,
	readJava,
} from "./check-test-faults.ts";
import { environmentForGitFixture } from "./lib/git-environment.ts";

const TESTS = "server/application/src/test/java/a";
const PRODUCT = "server/application/src/main/java/a";

function testClass(body: string, before = "") {
	return `${before}class FooTest {\n${body}\n}\n`;
}

function named(source: string) {
	return Object.entries(FAULTS)
		.filter(([, fault]) => fault.find(readJava(source)).length > 0)
		.map(([name]) => name);
}

const refused: Record<string, readonly string[]> = {
	"own-context": [
		testClass("@MockitoBean Mailer mailer;"),
		testClass(
			"@org.springframework.test.context.bean.override.mockito.MockitoSpyBean\nMailer mailer;",
		),
		testClass("", '@SpringBootTest(properties = { "a=b" })\n'),
		testClass("@TestConfiguration static class Beans {}"),
		testClass("void start() { new SpringApplicationBuilder(App.class).run(); }"),
	],
	"whole-table": [
		testClass("void clean() { databaseTestUtils.cleanDatabase(); }"),
		testClass("ReviewRepository reviews; void run() { assertThat(reviews.count()).isOne(); }"),
		testClass("ReviewRepository reviews; void run() { reviews.deleteAll(); }"),
		testClass("ReviewRepository reviews; void run() { assertThat(reviews.findAll()).hasSize(1); }"),
		testClass("ReviewRepository reviews; void run() { reviews.findAll().getFirst(); }"),
		testClass('void run() { count("select count(1) from review r"); }'),
		testClass(String.raw`void run() { count("SELECT count(*) " + "FROM \"user\""); }`),
		testClass('void run() { jdbc.update("DELETE FROM review"); jdbc.execute("TRUNCATE review"); }'),
	],
	"real-wait": [
		testClass("void run() { Thread.sleep(20); // NOPMD - a reason\n }"),
		testClass("void run() { TimeUnit.SECONDS.sleep(1); }"),
		testClass("", "import static java.lang.Thread.sleep;\n"),
		testClass("void run() { assertThat(latch.await(1, TimeUnit.SECONDS)).isFalse(); }"),
		testClass("void run() { await().during(Duration.ofSeconds(1)).until(this::quiet); }"),
	],
	"own-process": [
		testClass('void run() { new ProcessBuilder("node").start(); }'),
		testClass("PostgreSQLContainer db = new PostgreSQLContainer<>(IMAGE);"),
		testClass(
			"GenericContainer<?> store = new org.testcontainers.containers.GenericContainer<>(IMAGE);",
		),
	],
	"mocked-entity": [
		testClass("@Mock\n    private Workspace workspace;"),
		testClass("PullRequest pull = mock(PullRequest.class);"),
		testClass("User user = Mockito.spy(new User());"),
	],
	"only-mock-calls": [
		testClass("@Test void shouldSend() { feedback.send(); verify(client).post(any()); }"),
		testClass(
			"@Test void shouldNotSend() { feedback.send(); nothingSent(); } void nothingSent() { verifyNoInteractions(client); }",
		),
		testClass(
			"@Test void shouldAttach(ApplicationEventPublisher events) { relay.start(); verify(relay).attach(events); }",
		),
	],
	"no-check": [
		testClass("@Test void shouldLoad() {}"),
		testClass(
			"@ParameterizedTest @ValueSource(ints = { 1 }) void shouldLoad(int size) throws Exception { load(size); }\nvoid load(int size) { files.read(size); }",
		),
		testClass('@Test void shouldLoad() { log("assertThat(this)"); /* assertThat(it) */ }'),
	],
};

for (const [name, sources] of Object.entries(refused)) {
	void test(`${name} is found in each form`, () => {
		for (const source of sources) {
			assert.deepEqual(named(source), [name], source);
		}
	});
}

void test("a test that makes its own world and asserts on it has no fault", () => {
	for (const source of [
		testClass(
			`ReviewRepository reviews;
			/** Not a {@code @MockitoBean}, and no Thread.sleep(1). */
			@Test void shouldKeepTheReview() {
				var workspace = kit.workspace();
				assertThat(reviews.findAll()).filteredOn(review -> review.in(workspace)).hasSize(1);
				assertThat(count("SELECT count(*) FROM review WHERE workspace_id = ?", workspace.id())).isOne();
				assertThat(count("SELECT count(*) FROM \\"user\\" WHERE id = ?", 1)).isOne();
				await().untilAsserted(() -> assertThat(sent(workspace)).hasSize(1));
			}`,
			"class Other extends BaseIntegrationTest {}\n",
		),
		testClass(
			"@Test void shouldRefuse() { refuses(1); } void refuses(int id) { assertThatThrownBy(() -> read(id)); }",
		),
		testClass(
			`final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
			@Test void shouldTell() { store(); verify(events).publishEvent(new Stored(1)); }
			@Test void shouldTellOnce() { var told = mock(ApplicationEventPublisher.class); store(told); verify(told).publishEvent(any()); }
			@Test void shouldTellNobody() { store(); verifyNoInteractions(history, events); }`,
		),
		testClass('@Test void shouldRead() { read("""\n\\""" } \n"""); assertThat(rows()).isOne(); }'),
		testClass("@Test void shouldEnd() { StepVerifier.create(client.delete(1)).verifyComplete(); }"),
		testClass("@Test void shouldFitTogether() { ApplicationModules.of(App.class).verify(); }"),
		testClass(
			"@Test void shouldAnswer() { await().pollDelay(Duration.ZERO).untilAsserted(this::answered); }",
		),
		testClass('void count() { column("SELECT count(*) FROM review"); }', '@Tag("database")\n'),
	]) {
		assert.deepEqual(named(source), [], source);
	}
});

void test("a fault can move between the changed files, but none can come in", () => {
	const wait = testClass("void run() { Thread.sleep(20); }");
	const clean = testClass("");
	const [one, two] = [`${TESTS}/OneTest.java`, `${TESTS}/TwoTest.java`];
	assert.deepEqual(addedFaults(new Map([[one, wait]]), new Map([[two, wait]])), []);
	assert.deepEqual(addedFaults(new Map([[one, wait]]), new Map([[one, clean]])), []);
	const [problem = "", ...others] = addedFaults(
		new Map([[one, wait]]),
		new Map([
			[one, wait],
			[two, wait],
		]),
	);
	assert.deepEqual(others, []);
	assert.match(problem, /^real-wait: 1 more than before\. Wait for the event/u);
	assert.match(problem, /TwoTest\.java:2: void run\(\) \{ Thread\.sleep\(20\); \}$/u);
});

void test("the message names the new test, not the old ones of the same file", () => {
	const old = "@Test\nvoid shouldSend() { send(); verify(client).post(1); }";
	const added = "@Test\nvoid shouldRetry() { retry(); verify(client).post(2); }";
	const [problem = ""] = addedFaults(
		new Map([["One", testClass(old)]]),
		new Map([["One", testClass(`${old}\n${added}`)]]),
	);
	assert.match(problem, /^only-mock-calls: 1 more/u);
	assert.match(problem, /shouldRetry/u);
	assert.doesNotMatch(problem, /shouldSend/u);
});

void test("a product class has one test class in each tier", () => {
	const before = [
		`${PRODUCT}/ReviewQueue.java`,
		`${PRODUCT}/ReviewQueueLock.java`,
		`${TESTS}/ReviewQueueTest.java`,
	];
	for (const name of ["ReviewQueueIntegrationTest", "ReviewQueueLockTest", "ReviewDayTest"]) {
		assert.deepEqual(addedClasses(before, [...before, `${TESTS}/${name}.java`]), [], name);
	}
	const [problem = ""] = addedClasses(before, [...before, `${TESTS}/ReviewQueueOrderTest.java`]);
	assert.match(problem, /ReviewQueueOrderTest\.java: beside ReviewQueueTest$/u);
});

void test("a new product class does not turn two old test classes into a fault", () => {
	const before = [`${TESTS}/ReviewQueueOrderTest.java`, `${TESTS}/ReviewQueueTest.java`];
	assert.deepEqual(addedClasses(before, [...before, `${PRODUCT}/ReviewQueue.java`]), []);
});

void test("a component is tested in its story", () => {
	const [file, story] = ["ReviewTable.test.tsx", "ReviewTable.stories.tsx"];
	const one = 'it(\n\t"sorts",\n\t() => {});\n';
	const two = `${one}it(\n\t"opens",\n\t() => {});\n`;
	const [problem = ""] = addedComponentTests(new Map([[file, one]]), new Map([[file, two]]), {
		before: [story],
		after: [story],
	});
	assert.match(problem, /^beside-story: 1 more than before\. Check it in the play function/u);
	assert.match(problem, /ReviewTable\.test\.tsx:4: it\("opens"/u);
	assert.doesNotMatch(problem, /sorts/u);

	const none: ReadonlyMap<string, string> = new Map();
	const old = new Map([[file, two]]);
	const moved = new Map([[`work/${file}`, two]]);
	const accepted = [
		{
			name: "a component without a story",
			before: none,
			after: old,
			stories: { before: [], after: [] },
		},
		{
			name: "a new story beside an old test",
			before: old,
			after: old,
			stories: { before: [], after: [story] },
		},
		{
			name: "a component that moves",
			before: old,
			after: moved,
			stories: { before: [story], after: [`work/${story}`] },
		},
		{
			name: "a story that goes away",
			before: new Map([[file, one]]),
			after: old,
			stories: { before: [story], after: [] },
		},
	];
	for (const { name, before, after, stories } of accepted) {
		assert.deepEqual(addedComponentTests(before, after, stories), [], name);
	}
});

void test("the checkout is compared with its base", () => {
	const cwd = mkdtempSync(path.join(tmpdir(), "test-faults-"));
	const env = environmentForGitFixture();
	const git = (...args: string[]) =>
		execFileSync("git", args, { cwd, env, encoding: "utf8", stdio: "pipe" });
	const [one, two, three] = ["One", "Two", "Three"].map((name) => `${TESTS}/${name}Test.java`);
	assert.ok(one !== undefined && two !== undefined && three !== undefined);
	const write = (file: string, body: string) =>
		writeFileSync(path.join(cwd, file), testClass(body));
	const problems = () => check(cwd).problems.map((problem) => problem.split(":", 1)[0]);
	const previous = process.env.PR_BASE_SHA;
	try {
		mkdirSync(path.join(cwd, TESTS), { recursive: true });
		git("init", "--quiet");
		git("config", "user.name", "Test");
		git("config", "user.email", "test@example.invalid");
		write(one, "void run() { Thread.sleep(20); }");
		write(two, "/** Überall. */ void run() {}");
		git("add", "--all");
		git("commit", "--quiet", "-m", "base");
		process.env.PR_BASE_SHA = git("rev-parse", "HEAD").trim();
		assert.deepEqual(check(cwd), { changed: 0, problems: [] });

		write(two, "void run() { Thread.sleep(20); }");
		assert.deepEqual(problems(), ["real-wait"]);
		git("commit", "--quiet", "--all", "-m", "an edit adds a wait");
		assert.deepEqual(problems(), ["real-wait"]);

		rmSync(path.join(cwd, one));
		assert.deepEqual(check(cwd), { changed: 2, problems: [] });

		renameSync(path.join(cwd, two), path.join(cwd, three));
		git("add", "--all");
		assert.deepEqual(check(cwd), { changed: 3, problems: [] });
		write(three, "void run() { Thread.sleep(20); Thread.sleep(20); }");
		assert.deepEqual(problems(), ["real-wait"]);
		git("commit", "--quiet", "--all", "-m", "two waits");

		const component = path.join(cwd, "webapp/src/ReviewTable");
		mkdirSync(path.dirname(component), { recursive: true });
		writeFileSync(`${component}.stories.tsx`, "");
		writeFileSync(`${component}.test.tsx`, 'it("sorts", () => {});\n');
		process.env.PR_BASE_SHA = git("rev-parse", "HEAD").trim();
		assert.deepEqual(problems(), ["beside-story"]);
		git("add", "--all");
		git("commit", "--quiet", "-m", "a component");
		process.env.PR_BASE_SHA = git("rev-parse", "HEAD").trim();
		writeFileSync(`${component}.test.tsx`, 'it("sorts", () => {});\nit("opens", () => {});\n');
		assert.deepEqual(problems(), ["beside-story"]);
	} finally {
		if (previous === undefined) {
			delete process.env.PR_BASE_SHA;
		} else {
			process.env.PR_BASE_SHA = previous;
		}
		rmSync(cwd, { recursive: true, force: true });
	}
});

void test("a test that moves beside another one adds no test", () => {
	const cwd = mkdtempSync(path.join(tmpdir(), "test-faults-"));
	const env = environmentForGitFixture();
	const git = (...args: string[]) =>
		execFileSync("git", args, { cwd, env, encoding: "utf8", stdio: "pipe" });
	const previous = process.env.PR_BASE_SHA;
	try {
		for (const folder of [`${TESTS}/old`, PRODUCT]) {
			mkdirSync(path.join(cwd, folder), { recursive: true });
		}
		git("init", "--quiet");
		git("config", "user.name", "Test");
		git("config", "user.email", "test@example.invalid");
		writeFileSync(path.join(cwd, PRODUCT, "ReviewQueue.java"), "class ReviewQueue {}");
		writeFileSync(path.join(cwd, TESTS, "ReviewQueueTest.java"), testClass("void a() {}"));
		const order = testClass("void b() {}");
		writeFileSync(path.join(cwd, TESTS, "old/ReviewQueueOrderTest.java"), order);
		git("add", "--all");
		git("commit", "--quiet", "-m", "base");
		process.env.PR_BASE_SHA = git("rev-parse", "HEAD").trim();

		git("mv", `${TESTS}/old/ReviewQueueOrderTest.java`, `${TESTS}/ReviewQueueOrderTest.java`);
		assert.deepEqual(check(cwd).problems, []);
		// Under a new name it can be any test, so it counts as a new one.
		git("mv", `${TESTS}/ReviewQueueOrderTest.java`, `${TESTS}/ReviewQueueAgeTest.java`);
		assert.match(check(cwd).problems.join("\n"), /^second-class/u);
	} finally {
		if (previous === undefined) {
			delete process.env.PR_BASE_SHA;
		} else {
			process.env.PR_BASE_SHA = previous;
		}
		rmSync(cwd, { recursive: true, force: true });
	}
});

function classWithTests(...names: string[]) {
	return testClass(names.map((name) => `void ${name}() {}`).join("\n\t@Test\n\t"));
}

void test("a moved test with half of its tests replaced counts as a new one", () => {
	const cwd = mkdtempSync(path.join(tmpdir(), "test-faults-"));
	const env = environmentForGitFixture();
	const git = (...args: string[]) =>
		execFileSync("git", args, { cwd, env, encoding: "utf8", stdio: "pipe" });
	const previous = process.env.PR_BASE_SHA;
	try {
		for (const folder of [`${TESTS}/old`, PRODUCT]) {
			mkdirSync(path.join(cwd, folder), { recursive: true });
		}
		git("init", "--quiet");
		git("config", "user.name", "Test");
		git("config", "user.email", "test@example.invalid");
		writeFileSync(path.join(cwd, PRODUCT, "ReviewQueue.java"), "class ReviewQueue {}");
		writeFileSync(path.join(cwd, TESTS, "ReviewQueueTest.java"), testClass("void a() {}"));
		writeFileSync(
			path.join(cwd, TESTS, "old/ReviewQueueOrderTest.java"),
			classWithTests("first", "second", "third", "fourth"),
		);
		git("add", "--all");
		git("commit", "--quiet", "-m", "base");
		process.env.PR_BASE_SHA = git("rev-parse", "HEAD").trim();

		git("mv", `${TESTS}/old/ReviewQueueOrderTest.java`, `${TESTS}/ReviewQueueOrderTest.java`);
		writeFileSync(
			path.join(cwd, TESTS, "ReviewQueueOrderTest.java"),
			classWithTests("first", "second", "fifth", "sixth"),
		);
		git("add", "--all");
		assert.match(check(cwd).problems.join("\n"), /^second-class/u);
	} finally {
		if (previous === undefined) {
			delete process.env.PR_BASE_SHA;
		} else {
			process.env.PR_BASE_SHA = previous;
		}
		rmSync(cwd, { recursive: true, force: true });
	}
});
