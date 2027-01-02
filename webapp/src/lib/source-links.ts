import environment from "@/environment";

/** The source code of Hephaestus. */
export const REPOSITORY_URL = "https://github.com/hephaestus-build/Hephaestus";

/** Where a person proposes a change before they write it. */
export const IDEAS_URL = `${REPOSITORY_URL}/discussions/new?category=ideas`;

/** Where a person asks for help. */
export const SUPPORT_URL = `${REPOSITORY_URL}/discussions/categories/support`;

/** The form for a bug report. */
export const BUG_REPORT_URL = `${REPOSITORY_URL}/issues/new?template=bug.yml`;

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

/** The pull request of a branch. The search also answers for a branch that is not on GitHub yet. */
export function branchPullRequestUrl(branch: string): string {
	return `${REPOSITORY_URL}/pulls?q=${encodeURIComponent(`is:pr head:${branch}`)}`;
}

export function commitUrl(commit: string): string {
	return `${REPOSITORY_URL}/commit/${commit}`;
}
