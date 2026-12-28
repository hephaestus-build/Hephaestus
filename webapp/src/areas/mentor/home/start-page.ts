const startKey = (account: string) => `hephaestus.start-page.${account}`;
const workspaceEntry = /^\/w\/[a-z\d][a-z\d_-]*\/(?:work|practices|people|conversation)\/?$/u;
const viewOnly = /^\?view=(?:yours|workspace)$/u;

export function rememberStartPage(account: string, pathname: string, search: string) {
	if (pathname !== "/home" && !workspaceEntry.test(pathname)) {
		return;
	}
	try {
		const view = new URLSearchParams(search).get("view");
		localStorage.setItem(
			startKey(account),
			view === "yours" || view === "workspace" ? `${pathname}?view=${view}` : pathname,
		);
	} catch {
		// Browser storage may be disabled.
	}
}

export function lastStartPage(account: string) {
	try {
		const saved = localStorage.getItem(startKey(account));
		if (saved === null) {
			return null;
		}
		const [path, search] = saved.split("?");
		return path !== undefined &&
			(path === "/home" || workspaceEntry.test(path)) &&
			(search === undefined || viewOnly.test(`?${search}`))
			? saved
			: null;
	} catch {
		return null;
	}
}
