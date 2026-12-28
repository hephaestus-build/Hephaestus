import { redirect, type ParsedLocation } from "@tanstack/react-router";

declare module "@tanstack/react-router" {
	interface StaticDataRouteOption {
		redirectOnly?: true;
	}
}

export function redirectWorkspaceAdminLink(
	workspaceSlug: string,
	destination: string,
	location: ParsedLocation,
	fallbackHash = "",
): never {
	const hash = location.hash ? `#${location.hash}` : fallbackHash;
	throw redirect({
		href: `/w/${encodeURIComponent(workspaceSlug)}/${destination}${location.searchStr}${hash}`,
		replace: true,
	});
}
