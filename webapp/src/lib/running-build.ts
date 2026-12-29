import { isRelease } from "@/lib/source-links";

/** What runs on this server. */
export interface RunningBuild {
	version: string;
	/** The full commit ID. Absent where the server does not know it. */
	commit?: string;
	/** Only a developer's own server knows it. */
	branch?: string;
}

/** The version, or the commit of a build between two releases. Absent where neither is known. */
export function shortVersion({ version, commit }: RunningBuild) {
	return isRelease(version) ? version : commit?.slice(0, 7);
}
