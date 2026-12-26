import { readFileSync } from "node:fs";
import path from "node:path";

import { asRecord, asString, asStringArray, parseJson } from "./json.ts";

/**
 * The seconds each integration test class took, which Gradle partitions the numbered integration
 * shards by (docs/contributor/ci-cd.mdx § Integration shards). `shards` is the number of numbered
 * shards. The file is committed, so a run's partition changes only through a pull request.
 *
 * `contexts` names the recorded test context of a class. The partition assumes that the classes of
 * one recorded context share it in one JVM, where it boots once. The seconds of such a class leave
 * out its boot. `boots` estimates the seconds per start and can use one estimate for all contexts.
 * A class without a recorded context keeps its seconds with any boot. `dirties` lists the classes
 * recorded as closing their context, so that the next class boots it again. No run reports these three, so a
 * refresh keeps them for the classes that still run, and an entry can be older than the class.
 */
export interface Durations {
	shards: number;
	recordedAt: string;
	seconds: Record<string, number>;
	contexts: Record<string, string>;
	boots: Record<string, number>;
	dirties: string[];
}

export const COMMITTED = path.resolve(
	import.meta.dirname,
	"../../server/application/integration-test-durations.json",
);

/** The seconds of each database test class. Gradle splits the database test jobs by them. */
const COMMITTED_DATABASE = path.resolve(
	import.meta.dirname,
	"../../server/application/database-test-durations.json",
);

const parseSeconds = (value: unknown, label: string): Record<string, number> => {
	const parsed: Record<string, number> = {};
	for (const [name, time] of Object.entries(asRecord(value, label))) {
		if (typeof time !== "number" || !Number.isFinite(time) || time < 0) {
			throw new Error(`${label}: invalid seconds for ${name}`);
		}
		parsed[name] = time;
	}
	return parsed;
};

export function parseDurations(value: unknown, label: string): Durations {
	const document = asRecord(value, label);
	const { shards, recordedAt } = document;
	if (typeof shards !== "number" || !Number.isSafeInteger(shards) || shards < 1) {
		throw new Error(`${label}: shards must be a positive integer`);
	}
	if (typeof recordedAt !== "string" || !Number.isFinite(Date.parse(recordedAt))) {
		throw new Error(`${label}: recordedAt must be a timestamp`);
	}
	const classes = parseSeconds(document.seconds, `${label} seconds`);
	if (Object.keys(classes).length === 0) {
		throw new Error(`${label}: no classes`);
	}
	const contexts: Record<string, string> = {};
	for (const [name, key] of Object.entries(
		asRecord(document.contexts ?? {}, `${label} contexts`),
	)) {
		contexts[name] = asString(key, `${label} context of ${name}`);
	}
	const boots = parseSeconds(document.boots ?? {}, `${label} boots`);
	const dirties = [...asStringArray(document.dirties ?? [], `${label} dirties`)];
	return { shards, recordedAt, seconds: classes, contexts, boots, dirties };
}

const round = (seconds: number) => Math.round(seconds * 10) / 10;
const sum = (values: Iterable<number>) => [...values].reduce((total, value) => total + value, 0);
const mean = (values: readonly number[]) => sum(values) / values.length;
const byName = <T>(entries: Iterable<[string, T]>): Record<string, T> =>
	Object.fromEntries([...entries].toSorted(([a], [b]) => a.localeCompare(b)));

/** What the integration reports of one run say about one top-level class. */
export interface ClassMeasure {
	/** The seconds of the class without the context boots in `boots`. */
	seconds: number;
	/** The seconds of each test context boot that the class paid. */
	boots: readonly number[];
}

/** The seconds a class took, with its boots. */
export const measuredSeconds = (measure: ClassMeasure): number =>
	measure.seconds + sum(measure.boots);

/** The committed contexts, their boots and the classes that close theirs, for the classes that ran. */
function keptContexts(ran: ReadonlySet<string>, committed: Durations) {
	const contexts = Object.fromEntries(
		Object.entries(committed.contexts).filter(([name]) => ran.has(name)),
	);
	const used = new Set(Object.values(contexts));
	return {
		contexts,
		boots: Object.fromEntries(
			Object.entries(committed.boots).filter(([context]) => used.has(context)),
		),
		dirties: committed.dirties.filter((name) => ran.has(name)),
	};
}

/** The seconds that the file records for a class: without its boots when it has a context. */
const recordedSeconds = (name: string, measure: ClassMeasure, committed: Durations): number =>
	committed.contexts[name] === undefined ? measuredSeconds(measure) : measure.seconds;

/**
 * New durations from one run's measurements. A class that ran keeps the mean of its committed and
 * its measured seconds, so one slow run moves the partition only half way. A class that did not run
 * is gone.
 */
export function record(
	measured: ReadonlyMap<string, ClassMeasure>,
	committed: Durations,
	now: Date,
): Durations {
	return {
		shards: committed.shards,
		recordedAt: now.toISOString(),
		seconds: byName(
			[...measured].map(([name, measure]): [string, number] => {
				const value = recordedSeconds(name, measure, committed);
				const before = committed.seconds[name];
				return [name, round(before === undefined ? value : (before + value) / 2)];
			}),
		),
		...keptContexts(new Set(measured.keys()), committed),
	};
}

/**
 * The integration reports of one merge group: what they say about each class, and the seconds of
 * each numbered shard, with its boots. `current` says whether the run split the shards by the
 * committed file.
 */
export interface RunSeconds {
	classes: ReadonlyMap<string, ClassMeasure>;
	shards: readonly number[];
	current: boolean;
}

/** The least share of the measured classes that the committed file names. Gradle hashes the rest. */
export const MIN_COVERAGE = 0.95;
/**
 * How much the slowest numbered shard may exceed the median shard. Every shard has the same task
 * limit and runner speed varies, so the slowest shard sets the headroom of the whole suite.
 */
export const MAX_SHARD_EXCESS = 0.1;

/** Durations rebuilt from several runs: each class keeps its mean over the runs that ran it. */
export function rebuild(runs: readonly RunSeconds[], committed: Durations, now: Date): Durations {
	const measured = new Map<string, number[]>();
	for (const [name, measure] of runs.flatMap((run) => [...run.classes])) {
		measured.set(name, [...(measured.get(name) ?? []), recordedSeconds(name, measure, committed)]);
	}
	return {
		shards: committed.shards,
		recordedAt: now.toISOString(),
		seconds: byName(
			[...measured].map(([name, values]): [string, number] => [name, round(mean(values))]),
		),
		...keptContexts(new Set(measured.keys()), committed),
	};
}

const median = (values: readonly number[]): number => {
	const sorted = values.toSorted((a, b) => a - b);
	const middle = Math.floor(sorted.length / 2);
	return sorted.length % 2 === 1
		? (sorted[middle] ?? 0)
		: ((sorted[middle - 1] ?? 0) + (sorted[middle] ?? 0)) / 2;
};

export interface Drift {
	/** The share of the measured classes that the committed file names. */
	coverage: number;
	/** Mean seconds of each numbered shard over the current runs; empty without a current run. */
	shards: readonly number[];
	/** Why the committed file needs a refresh; empty when it does not. */
	reasons: readonly string[];
}

/**
 * Whether the committed file still splits the shards well. Coverage counts every run. Shard balance
 * counts only the runs that split by the committed file, because an older run used another split.
 */
export function drift(committed: Durations, runs: readonly RunSeconds[]): Drift {
	const classes = new Set(runs.flatMap((run) => [...run.classes.keys()]));
	const named = [...classes].filter((name) => committed.seconds[name] !== undefined).length;
	const coverage = classes.size === 0 ? 1 : named / classes.size;
	const current = runs.filter((run) => run.current);
	const shards =
		current.length === 0
			? []
			: Array.from(
					{ length: committed.shards },
					(_, shard) => sum(current.map((run) => run.shards[shard] ?? 0)) / current.length,
				);
	const reasons: string[] = [];
	if (coverage < MIN_COVERAGE) {
		reasons.push(
			`the file names ${named} of ${classes.size} measured classes (${(coverage * 100).toFixed(1)}%, at least ${MIN_COVERAGE * 100}% needed)`,
		);
	}
	if (shards.length > 0) {
		const slowest = Math.max(...shards);
		const middle = median(shards);
		if (slowest > middle * (1 + MAX_SHARD_EXCESS)) {
			reasons.push(
				`the slowest shard takes ${slowest.toFixed(0)} s, more than ${MAX_SHARD_EXCESS * 100}% over the median shard's ${middle.toFixed(0)} s`,
			);
		}
	}
	return { coverage, shards, reasons };
}

const shardsOf = (file: string): number =>
	parseDurations(parseJson(readFileSync(file, "utf8")), file).shards;

/** The number of numbered integration shards, which the CI matrix lists. */
export const committedShards = (): number => shardsOf(COMMITTED);

/** The number of database test jobs. */
export const committedDatabaseShards = (): number => shardsOf(COMMITTED_DATABASE);

/** The names that GitHub lists for the database test jobs. */
export function databaseJobs(): string[] {
	const count = committedDatabaseShards();
	return Array.from(
		{ length: count },
		(_, index) => `Build / Database migrations (${index + 1} of ${count})`,
	);
}
