import type { RouterHistory } from "@tanstack/react-router";
import { useSyncExternalStore } from "react";

function isPublicExamplePath(pathname: string) {
	return pathname === "/example" || pathname === "/example/";
}

/** The example can open before identity and deployment discovery have made a request. */
export function usePublicExamplePath(history: RouterHistory) {
	return useSyncExternalStore(history.subscribe, () =>
		isPublicExamplePath(history.location.pathname),
	);
}
