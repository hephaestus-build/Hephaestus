import { Link } from "@tanstack/react-router";
import { CircleStop, ClipboardCheck, Inbox, Pencil, Play, RotateCcw } from "lucide-react";
import { FeedbackModeBadge } from "@/areas/practices/vocabulary/FeedbackModeBadge";
import { FeedbackModeSourceNote } from "@/components/practice-vocabulary/FeedbackModeSourceNote";
import { Separator } from "@/components/ui/separator";
import { currentDefinition } from "@/lib/practice-definition";
import { feedbackModeDescription, feedbackModeSourceOf } from "@/lib/practice-feedback-mode";

import { cn } from "cn";
import type { Practice, PracticeDefinitionOptions } from "@/api/types.gen";
import { PRACTICE_SETUP_LEVEL_LABELS } from "@/areas/practices/admin/practices/practice-search";
import {
	canResetToCatalog,
	CatalogOriginNote,
} from "@/areas/practices/admin/practices/WorkspaceCatalogOriginBadge";
import { WorkspacePracticeDefinitionPreview } from "@/areas/practices/admin/practices/WorkspacePracticeDefinitionPreview";
import { PRACTICE_STATE_DEFS } from "@/areas/practices/vocabulary/practice-state-defs";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { GroupPill } from "@/components/practice-vocabulary/GroupPill";
import { practiceFormLevel } from "@/components/practice-vocabulary/practice-setup-address";
import { PracticeDefinitionSkeleton } from "@/components/practice-vocabulary/PracticeDefinitionSkeleton";
import { WorkTypeLabel } from "@/components/practice-vocabulary/WorkTypeLabel";
import { Button, buttonVariants } from "@/components/ui/button";
import { DrawerBody, DrawerFooter } from "@/components/ui/drawer";
import { Item, ItemContent, ItemDescription, ItemGroup, ItemTitle } from "@/components/ui/item";
import type { PanelState } from "@/lib/panel-state";
import { WorkspacePracticeWorkflow, type WorkflowSetup } from "./WorkspacePracticeWorkflow";

export type WorkspacePracticeState = PanelState<{
	practice: Practice;
	definitionOptions: PracticeDefinitionOptions;
	workflow?: PanelState<WorkflowSetup>;
	/** The group's display name, for the inheritance sentence. Absent when unassigned. */
	groupName?: string;
}>;

export interface WorkspacePracticePanelProps {
	workspaceSlug: string;
	state: WorkspacePracticeState;
	nested?: boolean;
	/** Where the level sits, from the drawer. */
	path: LevelPath;
	onResetToCatalog: () => void;
	/** Asks before the practice is stopped; see `WorkspaceStopPracticeDialog`. */
	onStop: (practice: Practice) => void;
	onResume: (practice: Practice) => void;
	/** A stop or a resume of this practice is in flight. */
	statePending: boolean;
}

export function WorkspacePracticePanel({
	workspaceSlug,
	state,
	nested,
	path,
	onResetToCatalog,
	onStop,
	onResume,
	statePending,
}: WorkspacePracticePanelProps) {
	if (state.status !== "ready") {
		return (
			<>
				<LevelHeader
					nested={nested}
					path={path}
					current={PRACTICE_SETUP_LEVEL_LABELS.practice}
					loading={state.status === "loading"}
				/>
				<DrawerBody>
					{state.status === "loading" ? (
						<PracticeDefinitionSkeleton />
					) : (
						<QueryErrorAlert
							error={state.error}
							title="We could not load this practice"
							pending={state.pending}
							onRetry={state.onRetry}
						/>
					)}
				</DrawerBody>
			</>
		);
	}

	const { practice, definitionOptions, groupName } = state;
	const definition = currentDefinition(practice);
	const stopped = practice.state === "STOPPED";
	const updateWaiting = practice.catalogOrigin.state === "UPDATE_WAITING";
	const resettable = canResetToCatalog(practice.catalogOrigin);

	return (
		<>
			<LevelHeader
				nested={nested}
				path={path}
				current={PRACTICE_SETUP_LEVEL_LABELS.practice}
				mark={<GroupPill size="lg" slug={practice.groupSlug} name={groupName} />}
				title={definition.name}
				description={
					<WorkTypeLabel
						itemKind={practice.kind}
						events={definitionOptions.itemTypes.find((type) => type.kind === practice.kind)?.events}
					/>
				}
			/>

			<DrawerBody>
				<div className="space-y-6">
					{stopped && (
						<Item variant="muted" size="sm">
							<ItemContent>
								<ItemTitle>
									<StatusBadge def={PRACTICE_STATE_DEFS.STOPPED} />
								</ItemTitle>
								<ItemDescription>{PRACTICE_STATE_DEFS.STOPPED.description}</ItemDescription>
							</ItemContent>
						</Item>
					)}
					{state.workflow && <WorkspacePracticeWorkflow state={state.workflow} />}
					<ItemGroup className="gap-2">
						<CatalogOriginNote
							origin={practice.catalogOrigin}
							kind="practice"
							action={
								(updateWaiting || resettable) && (
									<div className="mt-2 flex flex-wrap gap-2">
										{updateWaiting && (
											<Button
												size="sm"
												variant="outline"
												render={
													<Link
														to="/w/$workspaceSlug/admin/practices/releases"
														params={{ workspaceSlug }}
													/>
												}
											>
												<Inbox /> Catalog updates
											</Button>
										)}
										{resettable && (
											<Button size="sm" variant="outline" onClick={onResetToCatalog}>
												<RotateCcw /> Reset to catalog
											</Button>
										)}
									</div>
								)
							}
						/>
						<Item variant="muted" size="sm" role="listitem">
							<ItemContent>
								<ItemTitle className="flex flex-wrap items-center gap-2">
									<FeedbackModeBadge feedbackMode={practice.feedbackMode.effective} />
									<FeedbackModeSourceNote
										source={feedbackModeSourceOf(
											practice.feedbackMode,
											"PRACTICE",
											groupName ?? null,
										)}
										className="text-xs font-normal text-muted-foreground"
									/>
								</ItemTitle>
								<ItemDescription>{feedbackModeDescription(practice.feedbackMode)}</ItemDescription>
							</ItemContent>
						</Item>
					</ItemGroup>
					<Separator />
					<WorkspacePracticeDefinitionPreview
						slug={practice.slug}
						kind={practice.kind}
						definition={definition}
						version={practice.currentVersion.number}
						options={definitionOptions}
					/>
				</div>
			</DrawerBody>

			<DrawerFooter>
				<Link
					to="/w/$workspaceSlug/admin/practices/reviews/results"
					params={{ workspaceSlug }}
					search={{ practiceSlug: [practice.slug] }}
					className={cn(buttonVariants({ variant: "outline" }), "w-full sm:w-auto")}
				>
					<ClipboardCheck /> See review outcomes
				</Link>
				{/* One button that changes its words, so focus stays on it when the practice changes. */}
				<Button
					variant="outline"
					className="w-full sm:w-auto"
					pending={statePending}
					disabled={
						stopped &&
						state.workflow?.status === "ready" &&
						state.workflow.current?.blockedReason !== undefined
					}
					onClick={() => (stopped ? onResume(practice) : onStop(practice))}
				>
					{stopped ? <Play /> : <CircleStop />}
					{stopped ? "Resume practice" : "Stop practice"}
				</Button>
				<DetailStackLink
					entry={practiceFormLevel(practice.slug)}
					className={cn(buttonVariants(), "w-full sm:w-auto")}
				>
					<Pencil /> Edit practice
				</DetailStackLink>
			</DrawerFooter>
		</>
	);
}
