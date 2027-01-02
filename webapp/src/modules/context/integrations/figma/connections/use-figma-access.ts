import { useMutation } from "@tanstack/react-query";

import { confirmFigmaFile, revokeFigmaAccess, startFigmaAccess } from "@/api/sdk.gen";
import { toast } from "@/lib/toast";

import { authorizeAccess } from "./figma-access";

type Change = { kind: "authorize" | "revoke" } | { kind: "confirm"; fileKey: string };

/** What a member changes about their own access to restricted files of one connection. */
export function useFigmaAccess(
	path: { workspaceSlug: string; connectionId: number },
	onChange: () => Promise<unknown>,
) {
	return useMutation({
		gcTime: 0,
		mutationFn: async (change: Change) => {
			switch (change.kind) {
				case "authorize": {
					const { data } = await startFigmaAccess({ path, throwOnError: true });
					authorizeAccess(data.url, path);
					break;
				}
				case "confirm": {
					await confirmFigmaFile({ path, body: { fileKey: change.fileKey }, throwOnError: true });
					toast.success("You can open this file for 15 minutes.");
					break;
				}
				case "revoke": {
					await revokeFigmaAccess({ path, throwOnError: true });
					toast.success("Removed your Figma access and confirmations.");
					break;
				}
			}
		},
		onSettled: async () => {
			await onChange();
		},
	});
}
