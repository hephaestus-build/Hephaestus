import environment from "@/environment";

/** The source code of Hephaestus. */
export const REPOSITORY_URL = "https://github.com/hephaestus-build/Hephaestus";

/** The server's own placeholder, `0.0.0-development`, is not one. */
const RELEASE = /^(?!0\.0\.0)\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?$/u;

/** Whether a version has release notes. A commit or `nightly` has none. */
export function isRelease(version: string): boolean {
	return RELEASE.test(version);
}

/** What changed in the version that this server runs, or the list of releases for any other build. */
export function releaseNotesUrl(version: string = environment.version): string {
	return isRelease(version)
		? `${REPOSITORY_URL}/releases/tag/v${version}`
		: `${REPOSITORY_URL}/releases`;
}

export function commitUrl(commit: string): string {
	return `${REPOSITORY_URL}/commit/${commit}`;
}
