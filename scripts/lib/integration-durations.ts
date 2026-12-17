import { readFileSync } from "node:fs";
import path from "node:path";

import { asRecord, parseJson } from "./json.ts";

/**
 * The seconds each integration test class took, which Gradle partitions the numbered integration
 * shards by (docs/contributor/ci-cd.mdx § Integration shards). `shards` is the number of numbered
 * shards. The file is committed, so a run's partition changes only through a pull request.
 */
export interface Durations {
	shards: number;
	recordedAt: string;
	seconds: Record<string, number>;
}

export const COMMITTED = path.resolve(
	import.meta.dirname,
	"../../server/application/integration-test-durations.json",
);

export function parseDurations(value: unknown, label: string): Durations {
	const document = asRecord(value, label);
	const { shards, recordedAt } = document;
	if (typeof shards !== "number" || !Number.isSafeInteger(shards) || shards < 1) {
		throw new Error(`${label}: shards must be a positive integer`);
	}
	if (typeof recordedAt !== "string" || !Number.isFinite(Date.parse(recordedAt))) {
		throw new Error(`${label}: recordedAt must be a timestamp`);
	}
	const seconds: Record<string, number> = {};
	for (const [name, time] of Object.entries(asRecord(document.seconds, `${label} seconds`))) {
		if (typeof time !== "number" || !Number.isFinite(time) || time < 0) {
			throw new Error(`${label}: invalid seconds for ${name}`);
		}
		seconds[name] = time;
	}
	if (Object.keys(seconds).length === 0) {
		throw new Error(`${label}: no classes`);
	}
	return { shards, recordedAt, seconds };
}

const round = (seconds: number) => Math.round(seconds * 10) / 10;

/**
 * New durations from one run's measured seconds. A class that ran keeps the mean of its previous and
 * its measured seconds, so one slow run moves the partition only half way. A class that did not run
 * is gone.
 */
export function record(
	measured: ReadonlyMap<string, number>,
	previous: Durations | undefined,
	shards: number,
	now: Date,
): Durations {
	const seconds = Object.fromEntries(
		[...measured]
			.map(([name, value]): [string, number] => {
				const before = previous?.seconds[name];
				return [name, round(before === undefined ? value : (before + value) / 2)];
			})
			.toSorted(([a], [b]) => a.localeCompare(b)),
	);
	return { shards, recordedAt: now.toISOString(), seconds };
}

/**
 * The integration reports of one merge group: the seconds of each class, and the total of each
 * numbered shard. `current` says whether the run split the shards by the committed file.
 */
export interface RunSeconds {
	classes: ReadonlyMap<string, number>;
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
export function rebuild(runs: readonly RunSeconds[], shards: number, now: Date): Durations {
	const measured = new Map<string, number[]>();
	for (const run of runs) {
		for (const [name, seconds] of run.classes) {
			measured.set(name, [...(measured.get(name) ?? []), seconds]);
		}
	}
	const seconds = Object.fromEntries(
		[...measured]
			.map(([name, values]): [string, number] => [
				name,
				round(values.reduce((sum, value) => sum + value, 0) / values.length),
			])
			.toSorted(([a], [b]) => a.localeCompare(b)),
	);
	return { shards, recordedAt: now.toISOString(), seconds };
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
					(_, shard) =>
						current.reduce((sum, run) => sum + (run.shards[shard] ?? 0), 0) / current.length,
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

/** The number of numbered integration shards, which the CI matrix lists. */
export const committedShards = (): number =>
	parseDurations(parseJson(readFileSync(COMMITTED, "utf8")), COMMITTED).shards;
