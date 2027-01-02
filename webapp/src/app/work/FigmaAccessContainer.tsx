import { useFigmaAccess } from "@/areas/context/connections/figma/use-figma-access";
import { FileAccess } from "@/integrations/figma/components/FileAccess";
import { problemDetailOf } from "@/lib/problem-detail";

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
