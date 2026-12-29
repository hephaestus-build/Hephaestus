import { isRelease } from "@/lib/source-links";

/** What runs on this server. */
export interface RunningBuild {
	version: string;
	/** The full commit ID. Absent where the server does not know it. */
	commit?: string;
}

/** The version, or the commit of a build between two releases. A developer's own server has neither. */
export function shortVersion({ version, commit }: RunningBuild) {
	return isRelease(version) ? version : commit?.slice(0, 7);
}
