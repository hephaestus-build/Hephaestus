/**
 * Whole classes of bad tests that a change cannot add (docs/contributor/testing.mdx § Refused in a new test).
 *
 * There is no list of exceptions. The tests on the base are the allowance: a change may move a fault from one file to
 * another, but the changed files must not hold more of it in sum than before. `--report` counts what is left.
 *
 * It reads text, not types, so it judges a change in a second and before anything compiles.
 */
import { execFileSync } from "node:child_process";
import { existsSync, readFileSync } from "node:fs";
import path from "node:path";

import { debtBase } from "./lib/debt-ratchet.ts";
import { environmentWithoutGitRepository } from "./lib/git-environment.ts";
import { CAPTURE_LIMIT_BYTES } from "./lib/process.ts";

const REPO_ROOT = path.resolve(import.meta.dirname, "..");
const TESTS = "server/application/src/test/java";
const PRODUCT = "server/application/src/main/java";
const WEB = "webapp/src";

/** A test source: without comments, and once more with every string literal blank. The offsets of both match. */
interface Source {
	readonly text: string;
	readonly code: string;
}

interface Fault {
	/** What the test must do instead. */
	readonly instead: string;
	readonly find: (source: Source) => number[];
}

const TOKEN =
	/\/\*[\s\S]*?\*\/|\/\/[^\n]*|"""(?:\\[\s\S]|[^\\])*?"""|"(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])*'/gu;

function blank(text: string) {
	return text.replaceAll(/[^\n]/gu, " ");
}

export function readJava(source: string): Source {
	return {
		text: source.replaceAll(TOKEN, (token) => (token.startsWith("/") ? blank(token) : token)),
		code: source.replaceAll(TOKEN, blank),
	};
}

function offsets(text: string, pattern: RegExp) {
	return Array.from(text.matchAll(pattern), ({ index }) => index);
}

const CONTEXT = [
	"ActiveProfiles",
	String.raw`AutoConfigure\w+`,
	"ContextConfiguration",
	"ContextHierarchy",
	String.raw`Data\w+Test`,
	"DirtiesContext",
	"DynamicPropertySource",
	"Import",
	"ImportAutoConfiguration",
	"JdbcTest",
	"JsonTest",
	"MockBeans?",
	"MockitoBeans?",
	"MockitoSpyBeans?",
	"SpringBootTest",
	"SpringJUnit(?:Web)?Config",
	"SpyBeans?",
	"TestBean",
	"TestConfiguration",
	"TestPropertySource",
	"WebAppConfiguration",
	"WebMvcTest",
].join("|");
const OWN_CONTEXT = new RegExp(
	String.raw`@(?:[\w.]+\.)?(?:${CONTEXT})\b|\bnew\s+SpringApplicationBuilder\b|\bSpringApplication\s*\.\s*run\b`,
	"gu",
);

const WAIT =
	/\bThread\s*\.\s*sleep\b|\b[A-Z]{4,}\s*\.\s*sleep\s*\(|\bparkNanos\s*\(|\.\s*pollDelay\s*\(\s*(?!Duration\s*\.\s*ZERO\b)|\.\s*await\s*\([^;()]*\)\s*\)\s*\.\s*isFalse\b|\.\s*during\s*\(\s*Duration\b/gu;

const PROCESS =
	/\bnew\s+(?:[\w.]+\.)?(?:ProcessBuilder|\w*Container)\s*[(<]|\bgetRuntime\s*\(\s*\)\s*\.\s*exec\b|@(?:[\w.]+\.)?(?:Testcontainers|Container)\b/gu;

/** Entities that a test can build: a stubbed getter tests the stub. */
const ENTITY =
	"Commit|Identity|IdentityProvider|Organization|Practice|PracticeVersion|PullRequest|Repository|ReviewJob|User|Workspace";
const MOCKED_ENTITY = new RegExp(
	[
		String.raw`\b(?:mock|spy)\s*\(\s*(?:new\s+)?(?:${ENTITY})\b`,
		String.raw`@(?:Mock|Spy)\b(?:\s*\([^)]*\))?\s+(?:(?:private|protected|public)\s+)?(?:@Nullable\s+)?(?:${ENTITY})\s+\w+\s*;`,
	].join("|"),
	"gu",
);

const CLEAN = /\bcleanDatabase\s*\(\s*\)\s*;/gu;
/** A statement that ends without a condition. Adjacent literals are one statement. */
const WHOLE_TABLE_SQL =
	/"\s*(?:truncate\s[^"]*|(?:delete\s+from|select\s+count\((?:\*|1)\)\s+from)\s+(?:[\w.]|\\")+(?:\s+(?!(?:where|join|inner|left|cross)\b)\w+)?\s*)"/giu;
const JOINED = /"(?<gap>\s*\+\s*)"/gu;

function wholeTable({ text, code }: Source) {
	// These tests build, fill and compare whole schemas.
	if (/@Tag\s*\(\s*"database"\s*\)/u.test(text)) {
		return [];
	}
	const repositories = new Set(
		Array.from(code.matchAll(/\b\w*Repository\s+(?<name>\w+)\s*[;,)=]/gu), (match) => match[1]),
	);
	const names = [...repositories].join("|");
	const calls =
		names === ""
			? []
			: [
					String.raw`\b(?:${names})\s*\.\s*deleteAll(?:InBatch)?\s*\(\s*\)`,
					String.raw`\bassertThat\s*\(\s*(?:${names})\s*\.\s*count\s*\(\s*\)`,
					String.raw`\bassertThat\s*\(\s*(?:${names})\s*\.\s*findAll\s*\(\s*\)\s*\)\s*(?:\.\s*as\s*\([^)]*\)\s*)?\.\s*(?:has|is|single|first|containsExactly|satisfiesExactly)\w*`,
					String.raw`\b(?:${names})\s*\.\s*findAll\s*\(\s*\)\s*\.\s*(?:getFirst|get|iterator)\s*\(`,
				].flatMap((call) => offsets(code, new RegExp(call, "gu")));
	const statements = text.replaceAll(JOINED, (join) => " ".repeat(join.length));
	return [...offsets(code, CLEAN), ...calls, ...offsets(statements, WHOLE_TABLE_SQL)];
}

/** The offset of the bracket that closes the one at `open`. */
function closing(code: string, open: number, [left, right]: "()" | "{}") {
	let depth = 0;
	for (let index = open; index < code.length; index += 1) {
		if (code[index] === left) {
			depth += 1;
		} else if (code[index] === right) {
			depth -= 1;
			if (depth === 0) {
				return index;
			}
		}
	}
	return code.length;
}

const TEST = /@(?:Test|ParameterizedTest|RepeatedTest|TestFactory)\b/gu;
const METHOD = /\b(?<name>[a-z]\w*)\s*\(/gu;
/** A name that says that the call checks something. */
const CHECK =
	/\b(?:assert|expect|fail|await|check|require|andExpect|should|prove|returnsResult|verifyComplete|verifyError|verifyThenAssert)\w*\s*\(|\bverify\s*\(\s*\)/u;
const MOCK_CHECK = /\bverify\w*\s*\(|\bthen\s*\(/u;

/** A published event is an outcome that other modules act on, so a check of the publisher is a real check. */
function checksEvents({ code }: Source, reached: string) {
	const publishers = Array.from(
		code.matchAll(
			/\bApplicationEventPublisher\s+(?<declared>\w+)|\b(?<inferred>\w+)\s*=\s*mock\s*\(\s*ApplicationEventPublisher\b/gu,
		),
		({ groups }) => groups?.declared ?? groups?.inferred,
	);
	return (
		publishers.length > 0 &&
		new RegExp(
			String.raw`\b(?:verify\w*|then)\s*\([^;()]*\b(?:${publishers.join("|")})\b`,
			"u",
		).test(reached)
	);
}

/** The body of every method in the file, by its name. Overloads share an entry. */
function bodies(code: string) {
	const found = new Map<string, string>();
	const declared = new Map<number, string>();
	for (const match of code.matchAll(METHOD)) {
		const name = match.groups?.name ?? "";
		const end = closing(code, match.index + match[0].length - 1, "()");
		const open = /^\)\s*(?:throws\s+[\w.,\s]+)?\{/u.exec(code.slice(end, end + 400));
		if (
			open === null ||
			/\b(?:new|if|for|while|switch|catch|synchronized)\s*$/u.test(
				code.slice(Math.max(0, match.index - 14), match.index + name.length),
			)
		) {
			continue;
		}
		const start = end + open[0].length - 1;
		const body = code.slice(start, closing(code, start, "{}"));
		declared.set(match.index, body);
		found.set(name, `${found.get(name) ?? ""}\n${body}`);
	}
	return { found, declared };
}

/** Each test at its own name, with what it runs: its body, and the bodies of the methods of the file that it reaches. */
function testsOf({ code }: Source) {
	const { found, declared } = bodies(code);
	const starts = [...declared.keys()].toSorted((a, b) => a - b);
	return offsets(code, TEST).flatMap((at) => {
		const start = starts.find((index) => index > at);
		const body = start === undefined ? undefined : declared.get(start);
		if (start === undefined || body === undefined) {
			return [];
		}
		let reached = body;
		const seen = new Set<string>();
		for (let added = body; added !== "";) {
			const next = Array.from(added.matchAll(/\b(?<name>[a-z]\w*)\b/gu), ([name]) => name).filter(
				(name) => found.has(name) && !seen.has(name),
			);
			added = "";
			for (const name of new Set(next)) {
				seen.add(name);
				added += found.get(name) ?? "";
			}
			reached += added;
		}
		return [{ at: start, reached }];
	});
}

export const FAULTS: Readonly<Record<string, Fault>> = {
	"own-context": {
		instead:
			"Use the application that the integration tests share, and tell its fake providers what to answer, or replace a bean for one test with @OwnMock or @OwnSpy. Each other configuration, property or mock bean starts the server once more.",
		find: ({ code }) => offsets(code, OWN_CONTEXT),
	},
	"whole-table": {
		instead:
			"Make your own workspace and people, and read only their rows. Do not clear or count a table that other tests also write.",
		find: wholeTable,
	},
	"real-wait": {
		instead:
			"Wait for the event with Awaitility or a latch, or move the clock of the test. Do not wait for time to pass.",
		find: ({ code }) => offsets(code, WAIT),
	},
	"own-process": {
		instead:
			"Use the shared database and the fakes in the test process. Do not start a process or a container.",
		find: ({ code }) => offsets(code, PROCESS),
	},
	"mocked-entity": {
		instead:
			"Build the entity with TestEntities, or with its constructor and setters. A stubbed getter tests the stub.",
		find: ({ code }) => offsets(code, MOCKED_ENTITY),
	},
	"only-mock-calls": {
		instead:
			"Assert the resulting state, or what reached the fake provider. A call on a mock does not show that the behavior is right.",
		find: (source) =>
			testsOf(source)
				.filter(
					({ reached }) =>
						MOCK_CHECK.test(reached) && !CHECK.test(reached) && !checksEvents(source, reached),
				)
				.map(({ at }) => at),
	},
	"no-check": {
		instead: "Assert the behavior that the name of the test states.",
		find: (source) =>
			testsOf(source)
				.filter(({ reached }) => !MOCK_CHECK.test(reached) && !CHECK.test(reached))
				.map(({ at }) => at),
	},
};

const FIXED =
	/^(?<subject>.+?)(?<tier>Integration|Database|Migration|Arch(?:itecture)?|Live)?Test$/u;

function className(file: string) {
	return path.posix.basename(file, ".java");
}

/** What the class name says that it tests: a product class of the same package, and the tier. */
function subjectOf(file: string, product: ReadonlySet<string>) {
	const match = FIXED.exec(className(file));
	const folder = path.posix.dirname(file).replace(TESTS, PRODUCT);
	const words = match?.groups?.subject?.match(/[A-Z][a-z0-9]*|[A-Z]+/gu) ?? [];
	const subject = words
		.map((_, last) => `${folder}/${words.slice(0, last + 1).join("")}`)
		.findLast((name, last) => last > 0 && product.has(`${name}.java`));
	return subject === undefined ? subject : `${subject} ${match?.groups?.tier ?? "Unit"}`;
}

/** The test classes of each product class and tier that has more than one. */
export function secondClasses(files: readonly string[]) {
	const product = new Set(files.filter((file) => file.startsWith(PRODUCT)));
	const tests = files.filter((file) => file.startsWith(TESTS));
	const groups = Map.groupBy(tests, (file) => subjectOf(file, product));
	return [...groups].flatMap(([subject, group]) =>
		subject === undefined || group.length === 1 ? [] : [{ subject, group }],
	);
}

interface Site {
	readonly file: string;
	readonly line: number;
	readonly source: string;
}

export function sitesOf(files: ReadonlyMap<string, string>) {
	const sites = new Map<string, Site[]>(Object.keys(FAULTS).map((name) => [name, []]));
	for (const [file, raw] of files) {
		const source = readJava(raw);
		for (const [name, fault] of Object.entries(FAULTS)) {
			for (const at of fault.find(source)) {
				const line = raw.slice(0, at).split("\n").length;
				sites.get(name)?.push({ file, line, source: raw.split("\n")[line - 1]?.trim() ?? "" });
			}
		}
	}
	return sites;
}

function countIn(sites: readonly Site[], file: string) {
	return sites.filter((site) => site.file === file).length;
}

/** The message for a fault of which there is more than before, with the places that are new in their file. */
function risen(name: string, was: readonly Site[], sites: readonly Site[], instead: string) {
	if (sites.length <= was.length) {
		return [];
	}
	const more = sites.filter(({ file }) => countIn(sites, file) > countIn(was, file));
	const fresh = more.filter(
		(site) => !was.some(({ file, source }) => file === site.file && source === site.source),
	);
	const places = (fresh.length > 0 ? fresh : more).map(
		({ file, line, source }) => `  ${file}:${String(line)}: ${source}`,
	);
	return [
		`${name}: ${String(sites.length - was.length)} more than before. ${instead}\n${places.join("\n")}`,
	];
}

/** What the changed files hold more of than before. */
export function addedFaults(
	before: ReadonlyMap<string, string>,
	after: ReadonlyMap<string, string>,
): string[] {
	const old = sitesOf(before);
	return [...sitesOf(after)].flatMap(([name, sites]) =>
		risen(name, old.get(name) ?? [], sites, FAULTS[name]?.instead ?? ""),
	);
}

function secondCount(groups: ReturnType<typeof secondClasses>) {
	return groups.reduce((sum, { group }) => sum + group.length - 1, 0);
}

export function addedClasses(before: readonly string[], after: readonly string[]): string[] {
	const now = secondClasses(after);
	if (secondCount(now) <= secondCount(secondClasses(before))) {
		return [];
	}
	const old = new Set(before);
	const places = now.flatMap(({ group }) =>
		group
			.filter((file) => !old.has(file))
			.map((file) => {
				const others = group.filter((other) => other !== file).map(className);
				return `  ${file}: beside ${others.join(", ")}`;
			}),
	);
	// A new or renamed product class can turn two old test classes into a pair. That adds no test.
	if (places.length === 0) {
		return [];
	}
	return [
		`second-class: a product class has one test class in each tier. Put the test into the class that is there.\n${places.join("\n")}`,
	];
}

/** The tests that a component has outside its story, each at its line. */
function componentTests(files: ReadonlyMap<string, string>, stories: ReadonlySet<string>): Site[] {
	return [...files].flatMap(([file, raw]) =>
		stories.has(file.replace(/\.test\.tsx$/u, ".stories.tsx"))
			? raw.split("\n").flatMap((source, index, lines) => {
					if (!/^\s*(?:it|test)(?:\.\w+)*\s*[(<]/u.test(source)) {
						return [];
					}
					// The name of a long test is on the next line.
					const name = source.endsWith("(") ? (lines[index + 1] ?? "").trim() : "";
					return [{ file, line: index + 1, source: source.trim() + name }];
				})
			: [],
	);
}

/**
 * The component tests that a change adds beside a story. The old tests count with the old and the new stories: a story
 * that is new beside an old test adds no test, and neither does a component that moves with both files.
 */
export function addedComponentTests(
	before: ReadonlyMap<string, string>,
	after: ReadonlyMap<string, string>,
	stories: { readonly before: readonly string[]; readonly after: readonly string[] },
): string[] {
	return risen(
		"beside-story",
		componentTests(before, new Set([...stories.before, ...stories.after])),
		componentTests(after, new Set(stories.after)),
		"Check it in the play function of a story, which runs in a browser. Test what the component calculates as a function, without React.",
	);
}

function git(cwd: string, args: readonly string[], input?: string) {
	return execFileSync("git", args, {
		cwd,
		env: environmentWithoutGitRepository(),
		input,
		maxBuffer: CAPTURE_LIMIT_BYTES,
	});
}

/** The files that the gate reads: Java, and the tests and stories of components. */
const READ = /\.java$|\.(?:test|stories)\.tsx$/u;

/** The paths that a git command lists. Git reads an option after `--` as a path, so `-z` goes first. */
function listed(cwd: string, [command, ...rest]: readonly [string, ...string[]]) {
	return git(cwd, [command, "-z", ...rest])
		.toString("utf8")
		.split("\0")
		.filter((file) => READ.test(file));
}

function isTest(file: string) {
	return file.startsWith(TESTS) || file.endsWith(".test.tsx");
}

/** The files at the revision. One process reads all of them, because a package move changes thousands. */
function readRevision(cwd: string, revision: string, files: readonly string[]) {
	const output = git(
		cwd,
		["cat-file", "--batch"],
		files.map((file) => `${revision}:${file}\n`).join(""),
	);
	const sources = new Map<string, string>();
	let at = 0;
	for (const file of files) {
		const end = output.indexOf("\n", at);
		const size = /^\w+ blob (?<size>\d+)$/u.exec(output.toString("utf8", at, end))?.groups?.size;
		at = end + 1;
		if (size !== undefined) {
			sources.set(file, output.toString("utf8", at, at + Number(size)));
			at += Number(size) + 1;
		}
	}
	return sources;
}

function readTree(cwd: string, files: readonly string[]) {
	return new Map(
		files
			.filter((file) => existsSync(path.join(cwd, file)))
			.map((file) => [file, readFileSync(path.join(cwd, file), "utf8")]),
	);
}

function presentPaths(cwd: string) {
	return listed(cwd, [
		"ls-files",
		"--cached",
		"--others",
		"--exclude-standard",
		TESTS,
		PRODUCT,
		WEB,
	]).filter((file) => existsSync(path.join(cwd, file)));
}

/** The Java sources and the component tests, because each has faults of its own. */
function split(sources: ReadonlyMap<string, string>) {
	const { java = [], web = [] } = Object.groupBy(sources, ([file]) =>
		file.endsWith(".java") ? "java" : "web",
	);
	return { java: new Map(java), web: new Map(web) };
}

/** The tests that moved to another folder under their own name, from their old path to their new one. */
function movedTests(cwd: string, base: string) {
	const fields = git(cwd, [
		"diff",
		"--name-status",
		"-z",
		"-M90%",
		"--diff-filter=R",
		base,
		"--",
		TESTS,
	])
		.toString("utf8")
		.split("\0");
	const moved = new Map<string, string>();
	// Each rename is its status, its old path and its new path.
	for (let index = 0; index + 2 < fields.length; index += 3) {
		const [from = "", to = ""] = fields.slice(index + 1, index + 3);
		if (path.posix.basename(from) === path.posix.basename(to)) {
			moved.set(from, to);
		}
	}
	return moved;
}

/** What the checkout adds to the base, and how many test files it changes. */
export function check(cwd: string) {
	const base = debtBase("check-test-faults", cwd);
	const present = presentPaths(cwd);
	const committed = listed(cwd, ["ls-tree", "-r", "--name-only", base, TESTS, PRODUCT, WEB]);
	const known = new Set(committed);
	const moved = movedTests(cwd, base);
	const changed = [
		...new Set([
			...listed(cwd, ["diff", "--name-only", "--no-renames", base, "--", TESTS, WEB]),
			...present.filter((file) => !known.has(file)),
		]),
	].filter(isTest);
	const before = split(readRevision(cwd, base, changed));
	const after = split(readTree(cwd, changed));
	return {
		changed: changed.length,
		problems: [
			...addedFaults(before.java, after.java),
			...addedClasses(
				committed.map((file) => moved.get(file) ?? file),
				present,
			),
			...addedComponentTests(before.web, after.web, { before: committed, after: present }),
		],
	};
}

function report() {
	const present = presentPaths(REPO_ROOT);
	const { java, web } = split(readTree(REPO_ROOT, present.filter(isTest)));
	const sites = sitesOf(java).set("beside-story", componentTests(web, new Set(present)));
	for (const [name, found] of sites) {
		const files = new Set(found.map(({ file }) => file));
		console.log(`${name}: ${String(found.length)} in ${String(files.size)} files`);
	}
	console.log(`second-class: ${String(secondCount(secondClasses(present)))}`);
}

if (import.meta.main) {
	if (process.argv.includes("--report")) {
		report();
	} else {
		const { changed, problems } = check(REPO_ROOT);
		if (problems.length > 0) {
			console.error(
				`${problems.join("\n\n")}\n\nThere is no list of exceptions: docs/contributor/testing.mdx § Refused in a new test.`,
			);
			process.exitCode = 1;
		} else {
			console.log(`Test faults: none added in ${String(changed)} changed test files.`);
		}
	}
}
