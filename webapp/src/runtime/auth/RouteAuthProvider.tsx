import type { RouterHistory } from "@tanstack/react-router";
import type { ReactNode } from "react";

import { usePublicExamplePath } from "@/lib/use-public-example-path";

import { AuthProvider } from "./AuthContext";

export function RouteAuthProvider({
	history,
	children,
}: {
	history: RouterHistory;
	children: ReactNode;
}) {
	const publicExample = usePublicExamplePath(history);
	return <AuthProvider identifySession={!publicExample}>{children}</AuthProvider>;
}
