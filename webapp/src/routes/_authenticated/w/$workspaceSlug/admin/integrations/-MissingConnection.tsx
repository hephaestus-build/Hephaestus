import {
	LevelHeader,
	type LevelHeaderProps,
} from "@/components/patterns/details/drawer/LevelHeader";
import { DrawerBody } from "@/components/ui/drawer";
import { LevelNotAvailable } from "@/integrations/levels/LevelStates";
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
			<DrawerBody className="flex flex-col gap-6">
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
