import { ChevronRight, CircleAlert } from "lucide-react";
import { definitionFor } from "@/components/patterns/status/status-def";

import type { GroupAdoptionPreview } from "@/areas/learning/catalog/adoption/admin/catalog-adoption";
import { PRACTICE_SETUP_LEVEL_LABELS } from "@/areas/learning/catalog/adoption/admin/practice-search";
import { PracticeListSkeleton } from "@/areas/learning/catalog/adoption/admin/PracticeSkeletons";
import {
	CATALOG_GROUP_ACTION_DEFS,
	CATALOG_GROUP_CHANGE_ACTIONS,
} from "@/areas/learning/vocabulary/catalog-group-action-defs";
import { describeCatalogWorkflow } from "@/areas/learning/vocabulary/catalog-workflow";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { GroupPill } from "@/domain/learning/GroupPill";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { DrawerBody, DrawerFooter } from "@/components/ui/drawer";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemMedia,
	ItemTitle,
} from "@/components/ui/item";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";

export type GroupAdoptionState = PanelState<{
	preview: GroupAdoptionPreview;
	action: "idle" | "adding" | "stale";
}>;

export interface WorkspaceGroupAdoptionPanelProps {
	state: GroupAdoptionState;
	/** The preview the reader confirmed, as it stands on screen. */
	onConfirm: (preview: GroupAdoptionPreview) => void;
	onOpenPractice: (catalogSlug: string) => void;
	nested?: boolean;
	/** Where the level sits, from the drawer. */
	path: LevelPath;
}

export function WorkspaceGroupAdoptionPanel({
	state,
	onConfirm,
	onOpenPractice,
	nested,
	path,
}: WorkspaceGroupAdoptionPanelProps) {
	const preview = state.status === "ready" ? state.preview : undefined;
	const changes =
		preview?.actions.filter(({ action }) => CATALOG_GROUP_CHANGE_ACTIONS.includes(action)) ?? [];
	const restoring = changes.length > 0 && changes.every(({ action }) => action === "MOVE_TO_GROUP");
	let confirmLabel = `Add ${changes.length} ${changes.length === 1 ? "practice" : "practices"}`;
	if (state.status === "ready" && state.action === "adding") {
		confirmLabel = "Adding…";
	} else if (restoring) {
		confirmLabel = "Restore group";
	}

	return (
		<>
			<LevelHeader
				nested={nested}
				path={path}
				current={PRACTICE_SETUP_LEVEL_LABELS["catalog-group"]}
				loading={state.status === "loading"}
				mark={
					preview && (
						<GroupPill
							size="lg"
							slug={preview.slug}
							name={preview.definition.name}
							icon={preview.definition.icon}
							color={preview.definition.color}
						/>
					)
				}
				title={preview?.definition.name}
				description={
					preview &&
					(preview.disposition === "CREATE_CATALOG_GROUP"
						? "Creates this group in the workspace."
						: "Uses the existing workspace group without changing it.")
				}
			/>

			<DrawerBody className="space-y-6">
				<AlertRegion>
					{state.status === "ready" && state.action === "stale" && (
						<Alert variant="warning">
							<CircleAlert />
							<AlertTitle>The catalog changed while you were reading</AlertTitle>
							<AlertDescription>
								This is the current plan for the group. Nothing was added.
							</AlertDescription>
						</Alert>
					)}
				</AlertRegion>
				{state.status === "loading" && <PracticeListSkeleton rows={4} />}
				{state.status === "error" && (
					<QueryErrorAlert
						error={state.error}
						title="We could not load the current group definition"
						pending={state.pending}
						onRetry={state.onRetry}
					/>
				)}
				{state.status === "ready" && (
					<>
						{hasText(state.preview.definition.description) && (
							<p className="text-sm text-muted-foreground">
								{state.preview.definition.description}
							</p>
						)}
						<ItemGroup>
							{state.preview.practices.map((practice) => {
								const action =
									state.preview.actions.find(({ slug }) => slug === practice.slug)?.action ??
									"KEEP";
								const def = definitionFor(CATALOG_GROUP_ACTION_DEFS, action);
								return (
									<div key={practice.slug} role="listitem">
										<Item
											variant="outline"
											render={<button type="button" />}
											onClick={() => onOpenPractice(practice.slug)}
										>
											<ItemMedia variant="icon">
												<def.icon />
											</ItemMedia>
											<ItemContent className="min-w-0 text-left">
												<ItemTitle className="break-words">{practice.definition.name}</ItemTitle>
												<ItemDescription>{def.description}</ItemDescription>
												<span className="text-sm wrap-anywhere text-muted-foreground">
													Catalog workflow ·{" "}
													{describeCatalogWorkflow(
														practice.workflowPackage,
														practice.definition.reviewedBy.by,
													)}
												</span>
											</ItemContent>
											<ItemActions>
												<StatusBadge def={def} />
												<ChevronRight className="size-4 text-muted-foreground" aria-hidden="true" />
											</ItemActions>
										</Item>
									</div>
								);
							})}
						</ItemGroup>
					</>
				)}
			</DrawerBody>

			{state.status === "ready" && (
				<DrawerFooter>
					<Button
						onClick={() => onConfirm(state.preview)}
						disabled={changes.length === 0 || state.action === "adding"}
					>
						{confirmLabel}
					</Button>
				</DrawerFooter>
			)}
		</>
	);
}
