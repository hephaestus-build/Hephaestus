import { execFileSync } from "node:child_process";
import { createHash } from "node:crypto";
import { readFileSync } from "node:fs";
import path from "node:path";

import { CAPTURE_LIMIT_BYTES } from "./lib/process.ts";

/** The sources of the runtime that reviews work. Its tests and its documents do not change a review. */
const sources = [
	"runtime/package.json",
	"runtime/build.ts",
	"runtime/supervisor.ts",
	":(glob)runtime/*.capnp",
	"runtime/src",
];

export function reviewEngineInputs(root: string): string[] {
	const paths = execFileSync("git", ["ls-files", "-z", "--", ...sources], {
		cwd: root,
		encoding: "utf8",
		maxBuffer: CAPTURE_LIMIT_BYTES,
	});
	return paths
		.split("\0")
		.filter((file) => file !== "" && !file.endsWith(".test.ts"))
		.toSorted();
}

export function reviewEngineBuild(root: string): string {
	const hash = createHash("sha256");
	for (const file of reviewEngineInputs(root)) {
		hash
			.update(file)
			.update("\0")
			.update(
				createHash("sha256")
					.update(readFileSync(path.join(root, file)))
					.digest(),
			);
	}
	return hash.digest("hex");
}

if (import.meta.main) {
	console.log(reviewEngineBuild(process.cwd()));
}
