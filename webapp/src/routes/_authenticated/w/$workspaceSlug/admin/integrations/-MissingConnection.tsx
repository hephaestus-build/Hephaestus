import {
	LevelHeader,
	type LevelHeaderProps,
} from "@/components/patterns/details/drawer/LevelHeader";
import { LevelNotAvailable } from "@/components/patterns/status/LevelStates";
import { DrawerBody } from "@/components/ui/drawer";
import { WorkspaceProviderResourceCleanups } from "@/routes/_authenticated/-provider-resource-cleanup";

/** A cleanup at the provider can outlive the connection that left the catalog. */
export function MissingConnection({
	workspaceSlug,
	connectionId,
	header,
}: {
	workspaceSlug: string;
	connectionId?: number;
	header: Pick<LevelHeaderProps, "nested" | "path">;
}) {
	return (
		<>
			<LevelHeader {...header} current="Connection" />
			<DrawerBody className="space-y-6">
				<LevelNotAvailable what="connection" />
				{connectionId !== undefined && (
					<WorkspaceProviderResourceCleanups
						key={`${workspaceSlug}/${connectionId}`}
						workspaceSlug={workspaceSlug}
						connectionId={connectionId}
					/>
				)}
			</DrawerBody>
		</>
	);
}
