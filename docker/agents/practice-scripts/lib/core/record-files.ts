import { DIFF_SOURCE, TREE_SOURCE } from "../../kits/scm/sources.ts";

export interface CapturedText {
	source: string;
	path: string;
	stagedPath: string;
}

/** A JSON pointer identifies an extracted string only when this source also captured the record. */
export function recordFiles(texts: readonly CapturedText[]) {
	const bySource = new Map<string, Map<string, CapturedText>>();
	const staged = new Map<string, CapturedText>();
	for (const text of texts) {
		if (text.source === TREE_SOURCE || text.source === DIFF_SOURCE) {
			continue;
		}
		const files = bySource.get(text.source) ?? new Map<string, CapturedText>();
		files.set(text.path, text);
		bySource.set(text.source, files);
		staged.set(text.stagedPath, text);
	}
	return (source: string, path: string) => {
		const files = bySource.get(source);
		const text = files?.get(path) ?? staged.get(path);
		if (text?.source !== source) {
			return;
		}
		const fragment = text.path.indexOf("#/");
		const record = fragment === -1 ? undefined : files?.get(text.path.slice(0, fragment));
		return { stagedPath: text.stagedPath, recordPath: record?.stagedPath ?? text.stagedPath };
	};
}
