import { execFileSync } from "node:child_process";

import { environmentWithoutGitRepository } from "./git-environment.ts";
import { CAPTURE_LIMIT_BYTES } from "./process.ts";

/** The text of each `<revision>:<path>` that is a file. One process reads all of them, because a change can name thousands. */
export function readObjects(cwd: string, names: readonly string[]): Map<string, string> {
	const output = execFileSync("git", ["cat-file", "--batch"], {
		cwd,
		env: environmentWithoutGitRepository(),
		input: names.map((name) => `${name}\n`).join(""),
		maxBuffer: CAPTURE_LIMIT_BYTES,
	});
	const sources = new Map<string, string>();
	let at = 0;
	for (const name of names) {
		const end = output.indexOf("\n", at);
		const header = output.toString("utf8", at, end);
		const found = /^\w+ (?<type>\w+) (?<size>\d+)$/u.exec(header)?.groups;
		at = end + 1;
		if (found !== undefined) {
			const last = at + Number(found.size);
			if (found.type === "blob") {
				sources.set(name, output.toString("utf8", at, last));
			}
			at = last + 1;
		}
	}
	return sources;
}
