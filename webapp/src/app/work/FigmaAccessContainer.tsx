import { FileAccess } from "@/integrations/figma/components/FileAccess";
import { problemDetailOf } from "@/lib/problem-detail";
import { useFigmaAccess } from "@/modules/context/integrations/figma/connections/use-figma-access";

export function FigmaAccessContainer({
	workspaceSlug,
	connectionId,
	onChange,
}: {
	workspaceSlug: string;
	connectionId: number;
	onChange: () => Promise<unknown>;
}) {
	const request = useFigmaAccess({ workspaceSlug, connectionId }, onChange);
	return (
		<FileAccess
			pending={request.isPending ? request.variables.kind : undefined}
			error={request.isError ? problemDetailOf(request.error) : undefined}
			onStart={() => request.mutate({ kind: "authorize" })}
			onConfirm={(fileKey) => request.mutate({ kind: "confirm", fileKey })}
			onRevoke={() => request.mutate({ kind: "revoke" })}
		/>
	);
}
