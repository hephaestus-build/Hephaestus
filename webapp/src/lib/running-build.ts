import { commitUrl, isRelease } from "@/domain/items/source-links";
import { hasText } from "@/lib/text";

/** What runs on this server. */
export interface RunningBuild {
	version: string;
	/** The full commit ID. Absent where the server does not know it. */
	commit?: string;
	/** Only a developer's own server knows it. */
	branch?: string;
	/** When the server started. */
	startedAt?: string;
}

/** The version, or the commit of a build between two releases. Absent where neither is known. */
export function shortVersion({ version, commit }: RunningBuild) {
	return isRelease(version) ? version : commit?.slice(0, 7);
}

/** The build as text, for a bug report. */
export function buildText(server: string, { version, commit, branch }: RunningBuild) {
	return [
		`Hephaestus ${version} (${server})`,
		hasText(branch) && `Branch: ${branch}`,
		hasText(commit) && `Commit: ${commitUrl(commit)}`,
	]
		.filter(Boolean)
		.join("\n");
}
