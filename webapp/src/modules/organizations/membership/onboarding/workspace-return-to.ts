import { safeReturnTo } from "@/runtime/auth/return-to";

/**
 * Where the AI choice page leads back to: a page of this workspace, including after URL path
 * normalization, and never the page itself. Anything else is the workspace's home.
 */
export function workspaceReturnTo(value: string | undefined, workspaceSlug: string): string {
	const base = `/w/${encodeURIComponent(workspaceSlug)}`;
	const url = new URL(safeReturnTo(value), "https://workspace.invalid");
	let pathname: string;
	try {
		pathname = decodeURIComponent(url.pathname);
	} catch {
		return base;
	}
	const workspacePath = `/w/${workspaceSlug}`;
	if (
		// A second layer of encoding survives the one decode above, so `%252e%252e` is still a dot
		// segment in waiting; `safeReturnTo` only checks the fully decoded prefix, not the segments.
		pathname.includes("\\") ||
		pathname.includes("%") ||
		pathname.split("/").some((segment) => segment === "." || segment === "..") ||
		(pathname !== workspacePath && !pathname.startsWith(`${workspacePath}/`)) ||
		pathname === `${workspacePath}/onboarding` ||
		pathname.startsWith(`${workspacePath}/onboarding/`)
	) {
		return base;
	}
	return `${url.pathname}${url.search}${url.hash}`;
}
