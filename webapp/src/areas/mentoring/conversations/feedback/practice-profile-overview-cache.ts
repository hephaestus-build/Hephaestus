import {
	getOwnPracticeProfileOverviewOptions,
	getOwnPracticeProfileOverviewQueryKey,
} from "@/api/@tanstack/react-query.gen";

/** The reader's overview of their own practices in one workspace, for a route and a hook alike. */
export function practiceProfileOverviewRead(workspaceSlug: string) {
	return getOwnPracticeProfileOverviewOptions({ path: { workspaceSlug } });
}

/**
 * Every workspace's overview of the reader's own practices, for a change that touches them all, such
 * as the reader's AI choice. A module of its own, so a page that only invalidates the overview does not
 * load what reads it.
 */
export function practiceProfileOverviewQueryScope() {
	const [{ path: _path, ...scope }] = getOwnPracticeProfileOverviewQueryKey({
		path: { workspaceSlug: "" },
	});
	return [scope];
}
