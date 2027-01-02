import { createHash } from "node:crypto";

import { publish } from "#src/reviews/workflows/graph/publish.ts";
import { asking, askingOwn, catalog, shipped } from "./packages.ts";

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

type Asking = (typeof asking)[number];
function askingPackages<T extends Asking>(all: readonly T[]) {
	return all.map(({ data, ...item }) => {
		const runtimePackage = {
			...publish(`${item.workflow}.ts`, item.files["workflow.ts"], undefined, data),
			dependencies: [],
		};
		const executableDigest = createHash("sha256").update(runtimePackage.source).digest("hex");
		return { ...item, runtimePackage, executableDigest };
	});
}

// Compile only the pinned release once, independently of the number of workspaces.
export const release = packages();
export const releaseOfCriteria = askingPackages(asking);
export const releaseForPractices = askingPackages(askingOwn);
