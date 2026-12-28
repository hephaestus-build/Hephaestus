import { hasText } from "@/lib/text";

/** What runs on this server. */
export interface RunningBuild {
	version: string;
	/** The full commit ID. Absent where the server does not know it. */
	commit?: string;
}

/** The build as text, for a bug report. */
export function buildText(name: string | undefined, { version, commit }: RunningBuild) {
	const running = `Hephaestus ${version}${name === undefined ? "" : ` (${name})`}`;
	return hasText(commit) ? `${running}\nCommit: ${commit}` : running;
}
