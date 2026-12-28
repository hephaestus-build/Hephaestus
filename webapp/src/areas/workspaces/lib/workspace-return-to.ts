import { safeReturnTo } from "@/runtime/auth/return-to";

/**
 * Where a page that the reader passes through, such as the AI choice page or the example, leads
 * back to: Home or a page of this workspace, including after URL path normalization, and never
 * the page itself. Anything else is the workspace's home.
 */
export function workspaceReturnTo(
	value: string | undefined,
	workspaceSlug: string,
	ownPage: "onboarding" | "example",
): string {
	const base = `/w/${encodeURIComponent(workspaceSlug)}`;
	const url = new URL(safeReturnTo(value), "https://workspace.invalid");
	let pathname: string;
	try {
		pathname = decodeURIComponent(url.pathname);
	} catch {
		return base;
	}
	if (pathname === "/home") {
		return `/home${url.search}${url.hash}`;
	}
	const workspacePath = `/w/${workspaceSlug}`;
	if (
		// A second layer of encoding survives the one decode above, so `%252e%252e` is still a dot
		// segment in waiting; `safeReturnTo` only checks the fully decoded prefix, not the segments.
		pathname.includes("\\") ||
		pathname.includes("%") ||
		pathname.split("/").some((segment) => segment === "." || segment === "..") ||
		(pathname !== workspacePath && !pathname.startsWith(`${workspacePath}/`)) ||
		pathname === `${workspacePath}/${ownPage}` ||
		pathname.startsWith(`${workspacePath}/${ownPage}/`)
	) {
		return base;
	}
	return `${url.pathname}${url.search}${url.hash}`;
}
