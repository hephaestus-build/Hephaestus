import { access, mkdir, readdir, readFile, rename, rm, writeFile } from "node:fs/promises";
import path from "node:path";
import process from "node:process";
import { setTimeout as sleep } from "node:timers/promises";
import { parseArgs } from "node:util";

import { XMLParser } from "fast-xml-parser";
import { SyntaxValidator } from "fast-xml-validator";

import { defaultPort, ensureLocalEnvironment } from "./dev-env.ts";
import { migrationFilename, NEXT_CHANGELOG_DIRECTORY } from "./lib/changelog.ts";
import { isSet, positivePort, readEnvFile } from "./lib/env.ts";
import { asArray, asRecord } from "./lib/json.ts";
import { output, run, succeeds } from "./lib/process.ts";

const root = path.join(import.meta.dirname, "..");
const server = path.join(root, "server");
const dataDirectory = path.join(server, "postgres-data");
// liquibaseDiff produces no file when the schema matches.
const draft = path.join(server, "application/build/changelog_new.xml");

interface Config {
	env: Record<string, string | undefined>;
	ci: boolean;
	host: string;
	port: number;
}

const log = (message: string): void => console.log(`ℹ️  ${message}`);

async function config(): Promise<Config> {
	// Before anything moves `postgres-data`: the password must match the database that is there.
	if (process.env.CI !== "true") {
		await ensureLocalEnvironment();
	}
	const fileEnv = await readEnvFile(path.join(server, ".env"));
	const env = { ...fileEnv, ...process.env };
	return {
		env,
		ci: env.CI === "true",
		host: env.POSTGRES_HOST ?? "localhost",
		port: positivePort(env.POSTGRES_PORT ?? String(defaultPort("POSTGRES_PORT")), "POSTGRES_PORT"),
	};
}

async function checkEnvironment(value: Config): Promise<void> {
	await access(path.join(server, "build.gradle.kts"));
	await access(path.join(import.meta.dirname, "generate-mermaid-erd.ts"));
	if (!value.ci) {
		if (!(await succeeds("docker", ["info"]))) {
			throw new Error("Docker is installed but unavailable. Start the Docker daemon, then retry.");
		}
		if (!(await succeeds("docker", ["compose", "version"]))) {
			throw new Error("Docker Compose is required for local database utilities.");
		}
	} else if (!(await succeeds("pg_isready", ["--version"]))) {
		throw new Error("CI database utilities require 'pg_isready'.");
	}
}

async function waitForPostgres(value: Config): Promise<void> {
	for (let attempt = 0; attempt < 30; attempt += 1) {
		if (await succeeds("pg_isready", ["-h", value.host, "-p", String(value.port)])) {
			return;
		}
		await sleep(1000);
	}
	throw new Error("PostgreSQL failed to become ready after 30 seconds");
}

async function startPostgres(value: Config): Promise<void> {
	if (value.ci) {
		return waitForPostgres(value);
	}
	await run("docker", ["compose", "up", "-d", "--wait", "postgres"], { cwd: server });
	await run("docker", ["compose", "run", "--rm", "-T", "postgres-roles"], { cwd: server });
}

async function stopPostgres(value: Config): Promise<void> {
	if (!value.ci) {
		await run("docker", ["compose", "stop", "postgres"], { cwd: server });
		await run("docker", ["compose", "rm", "-f", "postgres"], { cwd: server });
	}
}

async function migrate(value: Config, diff = false, signal?: AbortSignal): Promise<void> {
	await run(
		process.execPath,
		[
			path.join(import.meta.dirname, "run-gradlew.ts"),
			":application:liquibaseUpdate",
			...(diff ? [":application:liquibaseDiff"] : []),
			`-PpostgresPort=${value.port}`,
			...(value.ci ? ["-PpackagedServer=true"] : []),
		],
		{
			cwd: server,
			env: {
				...value.env,
				POSTGRES_USER: "hephaestus_owner",
				SPRING_PROFILES_ACTIVE: "local",
			},
			signal,
		},
	);
}

async function generateErd(value: Config): Promise<void> {
	await run(
		"node",
		[
			"generate-mermaid-erd.ts",
			"--jdbc-url",
			`jdbc:postgresql://${value.host}:${value.port}/${value.env.POSTGRES_DB ?? "hephaestus"}`,
			"--username",
			"hephaestus_owner",
			"--output-dir",
			"../docs/contributor/erd",
			"--sources",
			"../server/application/src/main/java/de/tum/cit/aet/hephaestus",
		],
		{
			cwd: import.meta.dirname,
			env: { ...value.env, POSTGRES_PASSWORD: value.env.SPRING_LIQUIBASE_PASSWORD },
		},
	);
}

/** Applies the chain and diffs it against the JPA model; the draft XML, or undefined without drift. */
async function diffSchema(value: Config, signal?: AbortSignal): Promise<string | undefined> {
	await rm(draft, { force: true });
	await migrate(value, true, signal);
	return mappedDrift(await readFile(draft, "utf8").catch(() => ""));
}

const changeSetPattern = /<changeSet\b[^>]*>[\s\S]*?<\/changeSet>/gu;
const databaseOnly =
	/^<changeSet\b[^>]*>\s*<drop(?:Table|Column|View|Sequence|Index|ForeignKeyConstraint|UniqueConstraint|DefaultValue)\b/u;

/**
 * The differences of what an entity maps; undefined without any. SQL alone may own a table, a key or
 * a column, and Liquibase wants to drop each one. `ForeignKeyDirectionDatabaseTest` asks for the
 * owner of each table without an entity.
 */
export function mappedDrift(draftXml: string): string | undefined {
	const sets = draftXml.match(changeSetPattern) ?? [];
	const mapped = sets.filter((set) => !databaseOnly.test(set));
	if (mapped.length === 0) {
		return undefined;
	}
	return draftXml.replaceAll(changeSetPattern, (set) => (databaseOnly.test(set) ? "" : set));
}
const closingTag = "</databaseChangeLog>";

/**
 * Rewrites Liquibase's generated change sets into the repository's convention: ids numbered from
 * `<timestamp>-1`, one author, and either a new changelog file or more sets appended to the one this
 * branch already added.
 */
export function promoteDraft(draftXml: string, timestamp: number, existing?: string): string {
	const sets = draftXml.match(changeSetPattern) ?? [];
	if (sets.length === 0) {
		throw new Error("The draft contains no change sets");
	}
	const numbers = [...(existing ?? "").matchAll(/<changeSet id="\d+-(?<sequence>\d+)"/gu)].map(
		(match) => Number(match.groups?.sequence),
	);
	let next = Math.max(0, ...numbers);
	const renumbered = sets.map((set) =>
		set.replace(/<changeSet\b[^>]*>/u, () => {
			const parsed = asRecord(draftParser.parse(set), "change set document");
			const attributes = asRecord(asArray(parsed.changeSet, "change sets")[0], "change set");
			const transaction = transactionMode(attributes);
			const mode = transaction === undefined ? "" : ` runInTransaction="${transaction}"`;
			next += 1;
			return `<changeSet id="${timestamp}-${next}" author="hephaestus"${mode}>`;
		}),
	);
	const body = renumbered.map((set) => `    ${set}\n`).join("");
	if (isSet(existing)) {
		return existing.replace(closingTag, () => `${body}${closingTag}`);
	}
	return `<?xml version="1.0" encoding="UTF-8"?>
<databaseChangeLog xmlns="http://www.liquibase.org/xml/ns/dbchangelog" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xsi:schemaLocation="http://www.liquibase.org/xml/ns/dbchangelog https://www.liquibase.org/xml/ns/dbchangelog/dbchangelog-latest.xsd">
${body}${closingTag}
`;
}

const draftParser = new XMLParser({
	ignoreAttributes: false,
	isArray: (name) => name === "changeSet",
});
// The declarations the promoted changelog root carries; its schemaLocation is the promoter's own.
const rootNamespaces = new Map([
	["xmlns", "http://www.liquibase.org/xml/ns/dbchangelog"],
	["xmlns:xsi", "http://www.w3.org/2001/XMLSchema-instance"],
]);

function transactionMode(attributes: Record<string, unknown>): "true" | "false" | undefined {
	const value = attributes["@_runInTransaction"];
	if (value !== undefined && value !== "true" && value !== "false") {
		throw new Error("runInTransaction must be true or false");
	}
	return value;
}

/**
 * Checks an author-written draft before promotion. Promotion keeps only each change set's body and
 * replaces its opening tag and the changelog root, so anything else in the draft, a root attribute
 * other than the root's own namespace declarations and `xsi:schemaLocation`, or a change-set
 * attribute other than `id`, `author` and `runInTransaction` would be dropped or changed without a trace: all are
 * refused instead.
 */
export function validateDraft(draftXml: string): void {
	if (/<!DOCTYPE/iu.test(draftXml)) {
		throw new Error("The draft must not declare a DOCTYPE");
	}
	SyntaxValidator.validate(draftXml);
	const parsed: unknown = draftParser.parse(draftXml);
	const document = asRecord(parsed, "draft");
	const rootElement = document.databaseChangeLog;
	if (
		rootElement === undefined ||
		Object.keys(document).some((key) => !["?xml", "databaseChangeLog"].includes(key))
	) {
		throw new Error("The draft must be one <databaseChangeLog>");
	}
	const changelog: Record<string, unknown> =
		rootElement === "" ? {} : asRecord(rootElement, "databaseChangeLog");
	const rootDropped = Object.entries(changelog)
		.filter(([key]) => key.startsWith("@_"))
		.map(([key, value]) => [key.slice(2), value] as const)
		.filter(([name, value]) => name !== "xsi:schemaLocation" && rootNamespaces.get(name) !== value)
		.map(([name]) => name);
	if (rootDropped.length > 0) {
		throw new Error(
			`Promotion writes the standard Liquibase <databaseChangeLog> and would drop or change: ${rootDropped.join(", ")}`,
		);
	}
	const sets = asArray(changelog.changeSet ?? [], "change sets");
	const matched = draftXml.match(changeSetPattern) ?? [];
	if (sets.length === 0 || matched.length !== sets.length) {
		throw new Error("The draft contains no change sets, or one without a closing tag");
	}
	const outside = draftXml
		.replaceAll(changeSetPattern, "")
		.replace(/^<\?xml[^>]*\?>/u, "")
		.replaceAll(/<databaseChangeLog\b[^>]*>|<\/databaseChangeLog>/gu, "")
		.trim();
	if (outside !== "") {
		throw new Error(`Only change sets are promoted; move or remove: ${outside}`);
	}
	for (const set of sets) {
		const attributes = asRecord(set, "change set");
		transactionMode(attributes);
		const keys = Object.keys(attributes);
		const dropped = keys
			.filter(
				(key) =>
					key.startsWith("@_") &&
					key !== "@_id" &&
					key !== "@_author" &&
					key !== "@_runInTransaction",
			)
			.map((key) => key.slice(2));
		if (dropped.length > 0) {
			throw new Error(
				`Promotion keeps only id, author and runInTransaction on a change set and would drop: ${dropped.join(", ")}`,
			);
		}
		if (!keys.some((key) => !key.startsWith("@_"))) {
			throw new Error("A change set in the draft makes no change");
		}
	}
}

/** The changelog this layer added and its base does not have, if there is exactly one. */
async function branchChangelog(repository: string, baseRef: string): Promise<string | undefined> {
	const fallback = baseRef.startsWith("origin/")
		? baseRef.slice("origin/".length)
		: `origin/${baseRef}`;
	const mergeBase = await output("git", ["merge-base", "HEAD", baseRef], {
		cwd: repository,
	}).catch(async () => output("git", ["merge-base", "HEAD", fallback], { cwd: repository }));
	const base = mergeBase.trim();
	const added = await output(
		"git",
		["diff", "--name-only", "--diff-filter=A", base, "HEAD", "--", NEXT_CHANGELOG_DIRECTORY],
		{ cwd: repository },
	);
	const staged = await output(
		"git",
		["diff", "--cached", "--name-only", "--diff-filter=A", "--", NEXT_CHANGELOG_DIRECTORY],
		{ cwd: repository },
	);
	const untracked = await output(
		"git",
		["ls-files", "--others", "--exclude-standard", "--", NEXT_CHANGELOG_DIRECTORY],
		{
			cwd: repository,
		},
	);
	const files = `${added}\n${staged}\n${untracked}`
		.split("\n")
		.map((line) => line.trim())
		.filter((line) => line.endsWith(".xml"));
	const unique = [...new Set(files)];
	if (unique.length > 1) {
		throw new Error(`This branch adds several changelogs: ${unique.join(", ")}`);
	}
	return unique[0] === undefined ? undefined : path.join(repository, unique[0]);
}

/** Writes this branch's drift; includeAll discovers the file without a master.xml edit. */
export async function promote(
	draftXml: string,
	repository = root,
	baseRef = "origin/main",
): Promise<string> {
	const existing = await branchChangelog(repository, baseRef);
	if (existing !== undefined) {
		const xml = await readFile(existing, "utf8");
		const timestamp = /<changeSet id="(?<timestamp>\d+)-/u.exec(xml)?.groups?.timestamp;
		if (timestamp === undefined) {
			throw new Error(`Existing migration has no generated timestamp id: ${existing}`);
		}
		await writeFile(existing, promoteDraft(draftXml, Number(timestamp), xml));
		return existing;
	}

	const directory = path.join(repository, NEXT_CHANGELOG_DIRECTORY);
	await mkdir(directory, { recursive: true });
	const branchName = await output("git", ["branch", "--show-current"], { cwd: repository });
	const branch = branchName.trim();
	const entries = await readdir(directory);
	const fileName = migrationFilename(
		branch,
		entries.filter((file) => file.endsWith(".xml")),
	);
	const target = path.join(directory, fileName);
	await writeFile(target, promoteDraft(draftXml, Date.now()));
	return target;
}

async function withDatabase(
	value: Config,
	operation: (signal: AbortSignal) => Promise<void>,
): Promise<void> {
	if (value.ci) {
		await waitForPostgres(value);
		await operation(new AbortController().signal);
		return;
	}
	const backup = `${dataDirectory}-temp-${process.pid}`;
	const controller = new AbortController();
	let interrupted: NodeJS.Signals | undefined;
	const interrupt = (signal: NodeJS.Signals): void => {
		interrupted = signal;
		controller.abort(new Error("database operation interrupted"));
	};
	const sigint = (): void => interrupt("SIGINT");
	const sigterm = (): void => interrupt("SIGTERM");
	process.once("SIGINT", sigint);
	process.once("SIGTERM", sigterm);
	try {
		await withDisposableDatabase(
			dataDirectory,
			backup,
			async () => stopPostgres(value),
			async () => {
				controller.signal.throwIfAborted();
				await startPostgres(value);
				controller.signal.throwIfAborted();
				await operation(controller.signal);
				controller.signal.throwIfAborted();
			},
		);
	} finally {
		if (interrupted) {
			process.kill(process.pid, interrupted);
		}
	}
}

export async function withDisposableDatabase(
	data: string,
	backup: string,
	stop: () => Promise<void>,
	operation: () => Promise<void>,
): Promise<void> {
	await stop();
	const backedUp = await access(data)
		.then(() => true)
		.catch(() => false);
	if (backedUp) {
		await rename(data, backup);
	}
	let operationError: unknown;
	try {
		await operation();
	} catch (error) {
		operationError = error;
	}
	try {
		await stop();
	} catch (cleanupError) {
		const cleanup =
			cleanupError instanceof Error ? cleanupError : new Error("Database shutdown failed");
		if (operationError !== undefined) {
			const primary =
				operationError instanceof Error ? operationError : new Error("Database operation failed");
			throw new AggregateError([primary, cleanup], "Database operation and shutdown failed", {
				cause: cleanupError,
			});
		}
		throw cleanup;
	}
	await rm(data, { recursive: true, force: true });
	if (backedUp) {
		await rename(backup, data);
	}
	if (operationError !== undefined) {
		throw operationError instanceof Error ? operationError : new Error("Database operation failed");
	}
}

const commands = {
	"draft-changelog":
		"apply the chain, diff it against the JPA model, write the drift into this branch's changelog and refresh the ERD",
	"check-drift": "apply the chain and fail when the JPA model and the schema differ",
	"generate-erd": "apply the chain and regenerate the per-module diagrams in docs/contributor/erd",
} as const;

function usage(): string {
	return `Usage: node scripts/db-utils.ts <command> [--from-draft <file>]\n${Object.entries(
		commands,
	)
		.map(([name, help]) => `  ${name.padEnd(16)} ${help}`)
		.join(
			"\n",
		)}\n  --from-draft     draft-changelog only: promote this hand-written draft instead of the JPA diff`;
}

/** The command and its draft file; `--from-draft` belongs to `draft-changelog` alone. */
export function parseCommand(args: string[]): {
	command: string | undefined;
	help: boolean;
	fromDraft: string | undefined;
} {
	const { positionals, values } = parseArgs({
		args,
		allowPositionals: true,
		options: { help: { type: "boolean", short: "h" }, "from-draft": { type: "string" } },
	});
	const [command, ...extra] = positionals;
	if (extra.length > 0) {
		throw new Error(`Unexpected arguments: ${extra.join(" ")}`);
	}
	const fromDraft = values["from-draft"];
	if (fromDraft !== undefined && command !== "draft-changelog") {
		throw new Error("--from-draft applies only to draft-changelog");
	}
	return { command, help: values.help === true || command === "help", fromDraft };
}

async function main(): Promise<void> {
	const { command, help, fromDraft } = parseCommand(process.argv.slice(2));
	if (command === undefined || help) {
		console.log(usage());
		process.exitCode = help ? 0 : 1;
		return;
	}
	if (!(command in commands)) {
		console.error(`Unknown command: ${command}\n${usage()}`);
		process.exitCode = 1;
		return;
	}
	const authored = fromDraft === undefined ? undefined : await readFile(fromDraft, "utf8");
	if (authored !== undefined) {
		validateDraft(authored);
	}
	const value = await config();
	await checkEnvironment(value);
	if (command === "generate-erd") {
		log("Regenerating the ERD...");
		await startPostgres(value);
		await migrate(value);
		await generateErd(value);
		console.log("✅ ERD regenerated.");
		return;
	}
	if (command === "check-drift") {
		log("Checking the schema against the JPA model...");
		let drift: string | undefined;
		await withDatabase(value, async (signal) => {
			drift = await diffSchema(value, signal);
		});
		if (isSet(drift)) {
			console.error(`❌ The schema drifts from the JPA model:\n${drift}`);
			console.error("Run: vp run db:draft-changelog");
			process.exitCode = 1;
			return;
		}
		console.log("✅ The schema matches the JPA model.");
		return;
	}
	log("Drafting the changelog...");
	let written: string | undefined;
	await withDatabase(value, async (signal) => {
		const drift = authored ?? (await diffSchema(value, signal));
		if (!isSet(drift)) {
			return;
		}
		written = await promote(
			drift,
			root,
			isSet(process.env.GITHUB_BASE_REF) ? process.env.GITHUB_BASE_REF : "origin/main",
		);
		await migrate(value, false, signal);
		await generateErd(value);
	});
	if (written === undefined) {
		console.log("✅ The schema matches the JPA model; no changelog needed.");
		return;
	}
	console.log(`✅ Wrote ${path.relative(root, written)} and refreshed the ERD.`);
	console.log(
		"Review for data loss and upgrade safety: docs/contributor/database-migration.mdx. Refresh the ERD if you edit the changelog.",
	);
}

if (import.meta.main) {
	await main();
}
