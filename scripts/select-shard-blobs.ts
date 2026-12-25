/**
 * The web app's test report merges one blob per shard. "Re-run failed jobs" runs only the failed
 * shards again, and their artifacts carry the new attempt in their name. The shards that passed keep
 * the artifact of the attempt that ran them. Each shard writes the same file name in every attempt,
 * so the attempts cannot share one directory. This copies the files of each shard's newest attempt.
 * It fails when a shard has no blob, because a merge without that shard reports a low coverage that is not true.
 *
 * usage: select-shard-blobs <directory of downloaded artifacts> <directory the report merges>
 */
import { existsSync } from "node:fs";
import { cp, mkdir, readdir } from "node:fs/promises";
import path from "node:path";

const ARTIFACT = /^(?<shard>.+)-blob-(?<attempt>[1-9]\d*)$/u;

/** The newest artifact of each shard, by artifact name. Names that are not shard blobs are an error. */
export function newestPerShard(names: readonly string[]): string[] {
	const newest = new Map<string, { attempt: number; name: string }>();
	for (const name of names) {
		const groups = ARTIFACT.exec(name)?.groups;
		if (groups?.shard === undefined || groups.attempt === undefined) {
			throw new Error(`not a shard blob artifact: ${name}`);
		}
		const attempt = Number(groups.attempt);
		const current = newest.get(groups.shard);
		if (current === undefined || attempt > current.attempt) {
			newest.set(groups.shard, { attempt, name });
		}
	}
	return [...newest.values()].map((entry) => entry.name).toSorted();
}

/** The shards without a blob, by the names that vite.config.ts gives the files. */
export function missingShards(files: readonly string[]): string[] {
	const found = files.flatMap((file) => {
		const groups = /^blob-(?<shard>\d+)-of-(?<count>\d+)\.json$/u.exec(file)?.groups;
		return groups === undefined
			? []
			: [{ shard: Number(groups.shard), count: Number(groups.count) }];
	});
	const count = Math.max(0, ...found.map((blob) => blob.count));
	if (count === 0) {
		return ["every shard"];
	}
	return Array.from({ length: count }, (_, index) => index + 1)
		.filter((shard) => !found.some((blob) => blob.shard === shard))
		.map((shard) => `shard ${shard} of ${count}`);
}

if (import.meta.main) {
	const [downloaded, target] = process.argv.slice(2);
	if (downloaded === undefined || target === undefined) {
		throw new Error("usage: select-shard-blobs <downloaded> <target>");
	}
	const entries = existsSync(downloaded) ? await readdir(downloaded, { withFileTypes: true }) : [];
	await mkdir(target, { recursive: true });
	// download-artifact puts a single matching artifact's files straight into the folder, without a
	// subfolder; with one artifact there is only one attempt to choose.
	for (const file of entries.filter((entry) => entry.isFile())) {
		await cp(path.join(downloaded, file.name), path.join(target, file.name));
		process.stdout.write(`${file.name}\n`);
	}
	const selected = newestPerShard(
		entries.filter((entry) => entry.isDirectory()).map((entry) => entry.name),
	);
	for (const name of selected) {
		await cp(path.join(downloaded, name), target, { recursive: true });
		process.stdout.write(`${name}\n`);
	}
	const missing = missingShards(await readdir(target));
	if (missing.length > 0) {
		process.stdout.write(
			`::error title=Web app test report::No results of ${missing.join(" and ")}. That job was cancelled or could not upload them, or they expired after one day, so there is no report and no coverage for the whole suite.\n`,
		);
		process.exitCode = 1;
	}
}
