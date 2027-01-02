import { createHash } from "node:crypto";

import { publish } from "#src/reviews/workflows/graph/publish.ts";
import { asking, askingOwn } from "./packages.ts";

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
export const releaseOfCriteria = askingPackages(asking);
export const releaseForPractices = askingPackages(askingOwn);
