import { readFileSync } from "node:fs";
import path from "node:path";

import { asRecord, asString, asStringArray, parseJson } from "./json.ts";

/**
 * The seconds each integration test class took, which Gradle partitions the numbered integration
 * shards by (docs/contributor/ci-cd.mdx § Integration shards). `shards` is the number of numbered
 * shards. The file is committed, so a run's partition changes only through a pull request.
 *
 * `contexts` names the test context of each class that reported one. Classes of one context share it
 * in one JVM, and the context boots once there. The seconds of such a class leave out its boot, and
 * `boots` holds the mean seconds of one boot of each context. A class without a context, such as a
 * class that only an older report measured, keeps its seconds with any boot. `dirties` lists the
 * classes that close their context, so that the next class boots it again.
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
	/**
	 * The seconds of the boot that the first class of a JVM paid. It includes the warm-up of the JVM,
	 * which every shard pays once, so it counts in the measured seconds but not in a context's boot.
	 */
	warmup?: number;
	/** The test context of the class; an older report names none. */
	context?: string;
	/** Whether the class closes its context. */
	dirties: boolean;
}

/** The seconds a class took, with its boots. */
export const measuredSeconds = (measure: ClassMeasure): number =>
	measure.seconds + sum(measure.boots) + (measure.warmup ?? 0);

/**
 * The context of each class, and the classes that close theirs. A class takes its context from the
 * first measurement that names one, else from `previous`.
 */
function contextsOf(
	measurements: Iterable<[string, ClassMeasure]>,
	previous: Durations | undefined,
): { contexts: Map<string, string>; dirties: Set<string> } {
	const contexts = new Map<string, string>();
	const dirties = new Set<string>();
	const fallback: string[] = [];
	for (const [name, measure] of measurements) {
		if (contexts.has(name)) {
			continue;
		}
		if (measure.context === undefined) {
			fallback.push(name);
			continue;
		}
		contexts.set(name, measure.context);
		if (measure.dirties) {
			dirties.add(name);
		}
	}
	for (const name of fallback) {
		const context = previous?.contexts[name];
		if (!contexts.has(name) && context !== undefined) {
			contexts.set(name, context);
			if (previous?.dirties.includes(name) === true) {
				dirties.add(name);
			}
		}
	}
	return { contexts, dirties };
}

/** The mean seconds of one boot of each context, over every boot that its classes paid. */
function bootsOf(
	measurements: Iterable<[string, ClassMeasure]>,
	contexts: ReadonlyMap<string, string>,
): Map<string, number> {
	const samples = new Map<string, number[]>();
	for (const [name, measure] of measurements) {
		const context = contexts.get(name);
		if (context !== undefined && measure.boots.length > 0) {
			samples.set(context, [...(samples.get(context) ?? []), ...measure.boots]);
		}
	}
	return new Map([...samples].map(([context, boots]) => [context, mean(boots)]));
}

/**
 * New durations from one run's measurements. A class that ran keeps the mean of its previous and
 * its measured seconds, so one slow run moves the partition only half way. A class that did not run
 * is gone. The boot of each context moves half way too. Seconds with a boot and seconds without one
 * do not mix: when a class gains its context, it takes the measured seconds.
 */
export function record(
	measured: ReadonlyMap<string, ClassMeasure>,
	previous: Durations | undefined,
	shards: number,
	now: Date,
): Durations {
	const { contexts, dirties } = contextsOf(measured, previous);
	const classes = byName(
		[...measured].map(([name, measure]): [string, number] => {
			const value = contexts.has(name) ? measure.seconds : measuredSeconds(measure);
			const before = previous?.seconds[name];
			const comparable = (previous?.contexts[name] !== undefined) === contexts.has(name);
			return [name, round(before === undefined || !comparable ? value : (before + value) / 2)];
		}),
	);
	const boots = new Map(
		Object.entries(previous?.boots ?? {}).filter(([context]) =>
			[...contexts.values()].includes(context),
		),
	);
	for (const [context, boot] of bootsOf(measured, contexts)) {
		const before = boots.get(context);
		boots.set(context, before === undefined ? boot : (before + boot) / 2);
	}
	return {
		shards,
		recordedAt: now.toISOString(),
		seconds: classes,
		contexts: byName(contexts),
		boots: byName([...boots].map(([context, boot]): [string, number] => [context, round(boot)])),
		dirties: [...dirties].toSorted((a, b) => a.localeCompare(b)),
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

/**
 * Durations rebuilt from several runs, newest first: each class keeps its mean over the runs that ran
 * it, and each context the mean of its boots. A class takes its context from the newest run that
 * names one, else from `previous`, so that older reports without contexts still count.
 */
export function rebuild(
	runs: readonly RunSeconds[],
	shards: number,
	now: Date,
	previous?: Durations,
): Durations {
	const measurements = runs.flatMap((run) => [...run.classes]);
	const { contexts, dirties } = contextsOf(measurements, previous);
	const measured = new Map<string, number[]>();
	for (const [name, measure] of measurements) {
		const value = contexts.has(name) ? measure.seconds : measuredSeconds(measure);
		measured.set(name, [...(measured.get(name) ?? []), value]);
	}
	const boots = bootsOf(measurements, contexts);
	for (const context of new Set(contexts.values())) {
		const before = previous?.boots[context];
		if (!boots.has(context) && before !== undefined) {
			boots.set(context, before);
		}
	}
	return {
		shards,
		recordedAt: now.toISOString(),
		seconds: byName(
			[...measured].map(([name, values]): [string, number] => [name, round(mean(values))]),
		),
		contexts: byName(contexts),
		boots: byName([...boots].map(([context, boot]): [string, number] => [context, round(boot)])),
		dirties: [...dirties].toSorted((a, b) => a.localeCompare(b)),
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

/** The number of numbered integration shards, which the CI matrix lists. */
export const committedShards = (): number =>
	parseDurations(parseJson(readFileSync(COMMITTED, "utf8")), COMMITTED).shards;
