import { createHash } from "node:crypto";

import { publish } from "#src/reviews/workflows/graph/publish.ts";
import { catalog, shipped } from "./packages.ts";

export function verifyExecutable(workflow: string, executable: string) {
	const digest = createHash("sha256").update(executable).digest("hex");
	if (digest !== catalog.get(workflow)?.executable) {
		throw new Error(`The reviewed executable for ${workflow} changed.`);
	}
	return digest;
}
function packages() {
	return [...shipped.values()].map((item) => {
		const runtimePackage = {
			...publish(`${item.workflow}.ts`, item.files["workflow.ts"]),
			dependencies: [],
		};
		return {
			...item,
			runtimePackage,
			executableDigest: verifyExecutable(item.workflow, runtimePackage.source),
		};
	});
}

// Compile only the pinned release once, independently of the number of workspaces.
export const release = packages();
