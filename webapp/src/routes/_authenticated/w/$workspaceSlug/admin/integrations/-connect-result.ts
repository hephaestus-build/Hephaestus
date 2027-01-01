import { useNavigate } from "@tanstack/react-router";
import { useEffect } from "react";

import { connectFailureText } from "@/areas/context/connections/lib/connect-failure";
import { toast } from "@/lib/toast";

interface ConnectResult {
	status?: "success" | "error";
	reason?: string;
}

/**
 * Says once how a connect attempt at the provider ended, then removes it from the address. The
 * address only says that an answer came: `stored` decides whether the integration is connected.
 *
 * @param stored whether the workspace stores an active connection, or undefined until the server said so
 */
export function useConnectResult(
	name: string,
	{ status, reason }: ConnectResult,
	stored: boolean | undefined,
) {
	const navigate = useNavigate();
	useEffect(() => {
		if (status === undefined || (status === "success" && stored === undefined)) {
			return;
		}
		const id = "connect-result";
		if (status === "error") {
			toast.error(`Couldn’t connect ${name}`, {
				id,
				description: connectFailureText(reason),
			});
		} else if (stored === true) {
			toast.success(`${name} connected`, { id });
		}
		void navigate({
			to: ".",
			search: (previous: Record<string, unknown>) => ({
				...previous,
				status: undefined,
				reason: undefined,
				tool: undefined,
			}),
			replace: true,
			resetScroll: false,
		});
	}, [name, status, reason, stored, navigate]);
}
