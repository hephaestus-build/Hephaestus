import { useMutation } from "@tanstack/react-query";
import { confirmFigmaFile, revokeFigmaAccess, startFigmaAccess } from "@/api/sdk.gen";
import { authorizeAccess } from "@/integrations/figma/access";
import { FileAccess } from "@/integrations/figma/components/FileAccess";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

type Change = { kind: "authorize" | "revoke" } | { kind: "confirm"; fileKey: string };
export function FigmaAccess({
	workspaceSlug,
	connectionId,
	onChange,
}: {
	workspaceSlug: string;
	connectionId: number;
	onChange: () => Promise<unknown>;
}) {
	const path = { workspaceSlug, connectionId };
	const request = useMutation({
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
	return (
		<FileAccess
			pending={request.isPending ? request.variables.kind : undefined}
			error={
				request.isError
					? (problemDetailOf(request.error) ?? "Couldn’t check your Figma access. Try again.")
					: undefined
			}
			onStart={() => request.mutate({ kind: "authorize" })}
			onConfirm={(fileKey) => request.mutate({ kind: "confirm", fileKey })}
			onRevoke={() => request.mutate({ kind: "revoke" })}
		/>
	);
}
