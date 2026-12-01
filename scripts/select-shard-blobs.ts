/**
 * The web app's test report merges one blob per shard. "Re-run failed jobs" runs only the failed
 * shards again, and their artifacts carry the new attempt in their name. The shards that passed keep
 * the artifact of the attempt that ran them. Each shard writes the same file name in every attempt,
 * so the attempts cannot share one directory. This copies the files of each shard's newest attempt.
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

if (import.meta.main) {
	const [downloaded, target] = process.argv.slice(2);
	if (downloaded === undefined || target === undefined) {
		throw new Error("usage: select-shard-blobs <downloaded> <target>");
	}
	// No shard uploaded a blob: the merge then names every shard as missing, as it did before.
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
}
