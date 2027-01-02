import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import type { IntegrationCatalogEntry } from "@/api/types.gen";
import { ConnectionPause } from "@/areas/context/connections/admin/integrations/ConnectionPause";
import {
	connectionDetail,
	workspaceConnections,
	connectionCatalog,
} from "@/areas/context/connections/hooks/connection-cache";
import {
	pauseConnection,
	resumeConnection,
} from "@/areas/context/connections/hooks/connection-changes-cache";
import { syncStatusRead, syncJobsKey } from "@/areas/context/connections/hooks/sync-cache";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

function PauseSetup({
	workspaceSlug,
	connectionId,
	name,
}: {
	workspaceSlug: string;
	connectionId: number;
	name: string;
}) {
	const client = useQueryClient();
	const path = { workspaceSlug, id: connectionId };
	// The list behind the level reads the same rows, so the pause needs no request of its own.
	const listed = workspaceConnections(workspaceSlug);
	const connections = useQuery(listed);
	// A lost response can follow a saved change, so the stored state is read again in every case.
	const onSettled = async () => {
		const sync = { workspaceSlug, connectionId };
		await Promise.all(
			[
				listed.queryKey,
				connectionDetail(path).queryKey,
				connectionCatalog(workspaceSlug).queryKey,
				syncStatusRead(sync).queryKey,
				syncJobsKey(sync),
			].map(async (queryKey) => client.invalidateQueries({ queryKey })),
		);
	};
	const pause = useMutation({
		...pauseConnection,
		onError: (error) =>
			toast.error(`Couldn’t pause ${name}`, { description: problemDetailOf(error) }),
		onSettled,
	});
	const resume = useMutation({
		...resumeConnection,
		onError: (error) =>
			toast.error(`Couldn’t resume ${name}`, { description: problemDetailOf(error) }),
		onSettled,
	});
	return (
		<ConnectionPause
			name={name}
			state={panelState(connections, (rows) => ({
				status: "ready" as const,
				pause: rows.find((row) => row.id === connectionId)?.pause,
			}))}
			pending={pause.isPending || resume.isPending}
			onPause={() => pause.mutate({ path })}
			onResume={() => resume.mutate({ path })}
		/>
	);
}

/** The pause of the connection that a level shows, for an active connection of a tool that is enabled. */
export function pauseSetup(
	workspaceSlug: string,
	entry: IntegrationCatalogEntry | undefined,
	name: string,
) {
	return (
		entry?.connectionId !== undefined &&
		entry.connectionState === "ACTIVE" &&
		entry.noActionReason !== "NOT_ENABLED" && (
			<PauseSetup
				key={`${workspaceSlug}/${entry.connectionId}`}
				workspaceSlug={workspaceSlug}
				connectionId={entry.connectionId}
				name={name}
			/>
		)
	);
}
