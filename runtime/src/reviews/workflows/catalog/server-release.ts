import { mkdir, writeFile } from "node:fs/promises";
import path from "node:path";
import { release, releaseForPractices, releaseOfCriteria } from "./release.ts";

const output = process.argv[2];
if (output === undefined || !path.isAbsolute(output)) {
	throw new Error("Specify an absolute path for the workflow release.");
}
await mkdir(path.dirname(output), { recursive: true });
await writeFile(output, JSON.stringify([...release, ...releaseOfCriteria, ...releaseForPractices]));
