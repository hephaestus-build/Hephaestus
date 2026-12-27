import { readFileSync } from "node:fs";
import { citableTextIndex } from "../../../main/resources/agent/pi-folder-index.ts";
import { z } from "../../../main/resources/agent/work/practice-scripts/lib/core/practice-script.ts";

/** JobFolderIndexBuilder manifests with the exact bytes that each source staged. */
export function recordCapture(name: string) {
	const { contents, manifest } = z
		.object({
			contents: z.record(z.string(), z.string()),
			manifest: z.looseObject({ itemKind: z.string() }),
		})
		.parse(
			JSON.parse(readFileSync(new URL(`${name}-coverage-capture.json`, import.meta.url), "utf8")),
		);
	return { contents, manifest, texts: citableTextIndex(manifest) };
}
