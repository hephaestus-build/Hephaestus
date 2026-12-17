import { appendFile, glob, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";

import { XMLParser } from "fast-xml-parser";

import {
	type ClassMeasure,
	COMMITTED,
	drift,
	measuredSeconds,
	parseDurations,
	rebuild,
	record,
	type RunSeconds,
} from "./lib/integration-durations.ts";
import { asArray, asRecord, asString, isRecord, parseJson } from "./lib/json.ts";
import { output, run } from "./lib/process.ts";

/** What one Gradle JUnit report, which holds one class, says about its top-level class. */
export interface ClassReport extends ClassMeasure {
	/** The top-level class, which is what a shard selects. */
	name: string;
	/** Whether the report is the top-level class's own, not a `@Nested` class's. */
	topLevel: boolean;
}

/**
 * The line that TestContextKeyReporter logs after each class, which names its test context. The
 * key is a Java class name.
 */
const CONTEXT =
	/hephaestus-test-context=(?<key>[\w.$]+) boot=(?:true|false) dirties=(?<dirties>true|false)/gu;
/** The line that TestContextKeyReporter logs once a JVM, after it grouped the test classes. */
const SCAN = /hephaestus-test-context-scan contexts=\d+ millis=(?<millis>\d+)/gu;
/** Spring Boot's line after it started an application, which names the application class. */
const STARTED = /Started (?<application>[\w.$]+) in (?<seconds>\d+(?:\.\d+)?) seconds/gu;

/**
 * The top-level class, seconds and test context of one Gradle JUnit report. The suite's name is its
 * display name and Gradle shortens long report file names, so the class comes from the test cases.
 * A `@Nested` class (`Outer$Inner`) counts towards its top-level class. A report without test cases
 * measures nothing.
 *
 * A test context boot logs Spring Boot's started line with the test class as its application, as
 * `Outer` or `Outer.Inner`. A test that starts an application of its own logs another name, such as
 * `GradleWorkerMain`, and those seconds stay the class's own. Gradle also copies the output of each
 * `@Nested` class into the report of its top-level class, so a report counts only the started line
 * that names its own class, and its own context line, which TestContextKeyReporter logs last. The
 * seconds also leave out the grouping of the test classes, which only the first class of a JVM does.
 */
export function classSeconds(xml: string): ClassReport | undefined {
	const parsed: unknown = new XMLParser({ ignoreAttributes: false, parseTagValue: false }).parse(
		xml,
	);
	if (!isRecord(parsed) || !isRecord(parsed.testsuite)) {
		throw new Error("Expected a JUnit testsuite");
	}
	const time = Number(parsed.testsuite["@_time"]);
	if (!Number.isFinite(time) || time < 0) {
		throw new Error("A JUnit testsuite lacks its time");
	}
	const cases: unknown = parsed.testsuite.testcase;
	const first: unknown = Array.isArray(cases) ? cases[0] : cases;
	if (first === undefined) {
		return undefined;
	}
	const className = isRecord(first) ? first["@_classname"] : undefined;
	if (typeof className !== "string" || className === "") {
		throw new Error("A JUnit testcase lacks its class");
	}
	const out = parsed.testsuite["system-out"];
	const { boots, context, dirties, other } = logged(typeof out === "string" ? out : "", className);
	return {
		name: className.split("$")[0] ?? className,
		topLevel: !className.includes("$"),
		seconds: Math.max(0, time - other - boots.reduce((a, b) => a + b, 0)),
		boots,
		...(context === undefined ? {} : { context }),
		dirties,
	};
}

/**
 * What the system out of the report of `className` says about it: its boots, its context, and the
 * other seconds that are not its own.
 */
function logged(log: string, className: string) {
	const application = className.slice(className.lastIndexOf(".") + 1).replaceAll("$", ".");
	const boots = [...log.matchAll(STARTED)]
		.filter(({ groups }) => groups?.application === application)
		.map(({ groups }) => Number(groups?.seconds));
	const contexts = [...log.matchAll(CONTEXT)];
	const own = contexts.at(-1);
	// The first class of a JVM also groups every test class by context, just before its own context line.
	const after = contexts.at(-2)?.index ?? -1;
	const scan = [...log.matchAll(SCAN)].find(
		({ index }) => own !== undefined && index > after && index < own.index,
	);
	return {
		boots,
		context: own?.groups?.key,
		dirties: own?.groups?.dirties === "true",
		other: Number(scan?.groups?.millis ?? 0) / 1000,
	};
}

/**
 * What the reports below `directory`, or below the downloaded reports of one numbered `shard`, say
 * about each top-level class. When a run was attempted again, the report of the later attempt
 * (`…-reports-<attempt>/`) replaces the earlier one. A class takes the context of its own report, or
 * else of its first `@Nested` class.
 */
async function measure(directory: string, shard?: number): Promise<Map<string, ClassMeasure>> {
	const latest = new Map<string, { attempt: number; report: ClassReport }>();
	const reports = shard === undefined ? "" : `server-integration-${shard}-reports-*/`;
	for await (const file of glob(`${directory}/${reports}**/TEST-*.xml`)) {
		const attempt = Number(
			/-reports-(?<attempt>\d+)\//u.exec(path.relative(directory, file))?.groups?.attempt ?? 0,
		);
		const known = latest.get(path.basename(file));
		if (known !== undefined && known.attempt > attempt) {
			continue;
		}
		const report = classSeconds(await readFile(file, "utf8"));
		if (report !== undefined) {
			latest.set(path.basename(file), { attempt, report });
		}
	}
	const byClass = Map.groupBy(
		[...latest.values()].map(({ report }) => report),
		({ name }) => name,
	);
	return new Map(
		[...byClass].map(([name, classReports]): [string, ClassMeasure] => {
			const named = classReports.filter((report) => report.context !== undefined);
			const context = (named.find((report) => report.topLevel) ?? named[0])?.context;
			return [
				name,
				{
					seconds: classReports.reduce((total, report) => total + report.seconds, 0),
					boots: classReports.flatMap(({ boots }) => boots),
					...(context === undefined ? {} : { context }),
					dirties: classReports.some(({ dirties }) => dirties),
				},
			];
		}),
	);
}

async function summary(shard: string, directory: string): Promise<void> {
	const measured = [...(await measure(directory))]
		.map(([name, measurement]) => ({
			name,
			seconds: measuredSeconds(measurement),
			boot: measuredSeconds(measurement) - measurement.seconds,
		}))
		.toSorted((a, b) => b.seconds - a.seconds);
	const total = measured.reduce((sum, { seconds }) => sum + seconds, 0);
	const boots = measured.reduce((sum, { boot }) => sum + boot, 0);
	const lines = [
		`### Integration shard ${shard}: ${measured.length} classes, ${(total / 60).toFixed(1)} min, ${(boots / 60).toFixed(1)} min of it test context boots`,
		"",
		"Run one class locally: `./gradlew :application:integrationTest --tests <class>` from `server/`.",
		"",
		"| Class | Seconds | Context boot |",
		"|---|---:|---:|",
		...measured.map(
			({ name, seconds, boot }) => `| \`${name}\` | ${seconds.toFixed(1)} | ${boot.toFixed(1)} |`,
		),
	];
	const rendered = `${lines.join("\n")}\n`;
	if (process.env.GITHUB_STEP_SUMMARY === undefined) {
		process.stdout.write(rendered);
	} else {
		await appendFile(process.env.GITHUB_STEP_SUMMARY, rendered);
	}
}

/**
 * Records the integration reports of one CI/CD run, such as a recent merge group's, into the
 * committed file. A pull request carries the new partition, and its run tests every shard with it.
 */
async function refresh(runId: string): Promise<void> {
	if (!/^\d+$/u.test(runId)) {
		throw new Error("Usage: refresh <run-id>");
	}
	const directory = await mkdtemp(path.join(tmpdir(), "integration-reports-"));
	try {
		await run("gh", [
			"run",
			"download",
			runId,
			"--pattern",
			"server-integration-*-reports-*",
			"--dir",
			directory,
		]);
		const measured = await measure(directory);
		if (measured.size === 0) {
			throw new Error(`Run ${runId} has no integration reports`);
		}
		const committed = parseDurations(parseJson(await readFile(COMMITTED, "utf8")), COMMITTED);
		const durations = record(measured, committed, committed.shards, new Date());
		await writeFile(COMMITTED, `${JSON.stringify(durations, null, "\t")}\n`);
		console.log(`Recorded ${measured.size} integration classes from run ${runId}.`);
	} finally {
		await rm(directory, { recursive: true, force: true });
	}
}

/**
 * The merge groups that `drift` measures by default. One shard's time varies so much between runs
 * that the mean of fewer runs can cross `MAX_SHARD_EXCESS` on an even split, and each false refresh
 * moves classes into new JVMs.
 */
const DRIFT_RUNS = 10;

/** The exit code of `drift` when the committed file needs a refresh. */
const DRIFTED = 3;
const REPORTS = /^server-integration-(?<shard>\d+)-reports-\d+$/u;

/** The numbered shards whose integration reports a run still keeps. */
async function reportedShards(runId: number): Promise<Set<number>> {
	const listing = asRecord(
		parseJson(
			await output("gh", [
				"api",
				`repos/{owner}/{repo}/actions/runs/${runId}/artifacts?per_page=100`,
			]),
		),
		"artifacts",
	);
	const shards = new Set<number>();
	for (const artifact of asArray(listing.artifacts, "artifacts")) {
		const { name, expired } = asRecord(artifact, "artifact");
		const shard = REPORTS.exec(asString(name, "artifact name"))?.groups?.shard;
		if (shard !== undefined && expired !== true) {
			shards.add(Number(shard));
		}
	}
	return shards;
}

/**
 * Rebuilds the durations from the last `count` green merge groups that ran every numbered shard, and
 * exits with {@link DRIFTED} when the committed file covers too few classes or splits the shards
 * unevenly. With `write`, it also writes the rebuilt file, which a pull request then carries.
 */
async function checkDrift(count: number, write: boolean): Promise<void> {
	const committed = parseDurations(parseJson(await readFile(COMMITTED, "utf8")), COMMITTED);
	const lastChange = await output("git", ["log", "-1", "--format=%cI", "--", COMMITTED]);
	const changedAt = Date.parse(lastChange.trim());
	const listing = asRecord(
		parseJson(
			await output("gh", [
				"api",
				"repos/{owner}/{repo}/actions/workflows/cicd.yml/runs?event=merge_group&status=success&per_page=50",
			]),
		),
		"runs",
	);
	const directory = await mkdtemp(path.join(tmpdir(), "integration-reports-"));
	const runs: RunSeconds[] = [];
	try {
		for (const value of asArray(listing.workflow_runs, "runs")) {
			if (runs.length === count) {
				break;
			}
			const { id, created_at: createdAt } = asRecord(value, "run");
			if (typeof id !== "number") {
				throw new TypeError("A run lacks its id");
			}
			const shards = await reportedShards(id);
			if (!Array.from({ length: committed.shards }, (_, i) => i + 1).every((n) => shards.has(n))) {
				continue;
			}
			const reports = path.join(directory, String(id));
			await run(
				"gh",
				[
					"run",
					"download",
					String(id),
					"--pattern",
					"server-integration-*-reports-*",
					"--dir",
					reports,
				],
				{ stdout: "stderr" },
			);
			const totals: number[] = [];
			for (let shard = 1; shard <= committed.shards; shard += 1) {
				const measured = await measure(reports, shard);
				totals.push(
					[...measured.values()].reduce(
						(sum, measurement) => sum + measuredSeconds(measurement),
						0,
					),
				);
			}
			runs.push({
				classes: await measure(reports),
				shards: totals,
				current: Date.parse(asString(createdAt, "run created_at")) >= changedAt,
			});
			console.log(`Measured merge group run ${id}.`);
		}
	} finally {
		await rm(directory, { recursive: true, force: true });
	}
	if (runs.length === 0) {
		throw new Error("No green merge group keeps the integration reports of every shard");
	}
	const result = drift(committed, runs);
	console.log(
		`Coverage ${(result.coverage * 100).toFixed(1)}% over ${runs.length} runs. Shard seconds: ${
			result.shards.length === 0
				? "no run split by the committed file yet"
				: result.shards.map((seconds) => seconds.toFixed(0)).join(", ")
		}.`,
	);
	if (result.reasons.length === 0) {
		console.log("The committed integration test durations still split the shards well.");
		return;
	}
	for (const reason of result.reasons) {
		console.log(`Refresh needed: ${reason}.`);
	}
	if (write) {
		const rebuilt = rebuild(runs, committed.shards, new Date(), committed);
		await writeFile(COMMITTED, `${JSON.stringify(rebuilt, null, "\t")}\n`);
		console.log(`Wrote ${Object.keys(rebuilt.seconds).length} classes from ${runs.length} runs.`);
	}
	process.exitCode = DRIFTED;
}

async function main(): Promise<void> {
	const [command, ...args] = process.argv.slice(2);
	switch (command ?? "") {
		// refresh <run-id>
		case "refresh": {
			await refresh(args[0] ?? "");
			return;
		}
		// drift [--runs <n>] [--write]
		case "drift": {
			const runs = args.includes("--runs") ? Number(args[args.indexOf("--runs") + 1]) : DRIFT_RUNS;
			if (!Number.isSafeInteger(runs) || runs < 1) {
				throw new Error("Usage: drift [--runs <n>] [--write]");
			}
			await checkDrift(runs, args.includes("--write"));
			return;
		}
		// summary <shard> <report-directory>
		case "summary": {
			const [shard, directory] = args;
			if (shard === undefined || directory === undefined) {
				throw new Error("Usage: summary <shard> <report-directory>");
			}
			await summary(shard, directory);
			return;
		}
		default: {
			throw new Error(
				"Usage: integration-test-durations.ts refresh <run-id> | drift [--runs <n>] [--write] | summary <shard> <reports>",
			);
		}
	}
}

if (import.meta.main) {
	await main();
}
