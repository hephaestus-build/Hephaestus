import { CircleAlert, Copy, ShieldCheck } from "lucide-react";
import { definitionFor } from "@/components/patterns/status/status-def";

import { cn } from "cn";
import type { PracticeDefinitionOptions } from "@/api/types.gen";
import type { PracticeAdoptionPreview } from "@/areas/practices/admin/practices/catalog-adoption";
import { PRACTICE_SETUP_LEVEL_LABELS } from "@/areas/practices/admin/practices/practice-search";
import { WorkspacePracticeDefinitionPreview } from "@/areas/practices/admin/practices/WorkspacePracticeDefinitionPreview";
import {
	UNKNOWN_CATALOG_AVAILABILITY_DEF,
	CATALOG_AVAILABILITY_DEFS,
} from "@/areas/practices/vocabulary/catalog-availability-defs";
import { FeedbackModeBadge } from "@/areas/practices/vocabulary/FeedbackModeBadge";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { GroupPill } from "@/components/practice-vocabulary/GroupPill";
import { PracticeDefinitionSkeleton } from "@/components/practice-vocabulary/PracticeDefinitionSkeleton";
import {
	Accordion,
	AccordionContent,
	AccordionItem,
	AccordionTrigger,
} from "@/components/ui/accordion";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button, buttonVariants } from "@/components/ui/button";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { DrawerBody, DrawerFooter } from "@/components/ui/drawer";
import {
	Item,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemMedia,
	ItemTitle,
} from "@/components/ui/item";
import { Separator } from "@/components/ui/separator";
import { WorkTypeLabel } from "@/integrations/items/WorkTypeLabel";
import type { PanelState } from "@/lib/panel-state";
import {
	AUTOMATIC_WORK_COPY_OFF_DESCRIPTION,
	FEEDBACK_MODE_DESCRIPTIONS,
	WORKSPACE_DEFAULT_SOURCE,
} from "@/lib/practice-feedback-mode";
import { hasText } from "@/lib/text";

export type PracticeAdoptionState = PanelState<{
	preview: PracticeAdoptionPreview;
	definitionOptions: PracticeDefinitionOptions;
	action: "idle" | "adding" | "stale";
}>;

export interface WorkspacePracticeAdoptionPanelProps {
	state: PracticeAdoptionState;
	/** The preview the reader confirmed, as it stands on screen. */
	onAdopt: (preview: PracticeAdoptionPreview) => void;
	nested?: boolean;
	/** Where the level sits, from the drawer. */
	path: LevelPath;
}

/** What the path calls this level: a practice the instance catalog offers, not one this workspace has. */
const LEVEL_LABEL = PRACTICE_SETUP_LEVEL_LABELS["catalog-practice"];

export function WorkspacePracticeAdoptionPanel({
	state,
	onAdopt,
	nested,
	path,
}: WorkspacePracticeAdoptionPanelProps) {
	if (state.status !== "ready") {
		return <PracticeAdoptionPlaceholder state={state} nested={nested} path={path} />;
	}
	const { preview, definitionOptions, action } = state;
	const availability = definitionFor(
		CATALOG_AVAILABILITY_DEFS,
		preview.availability,
		UNKNOWN_CATALOG_AVAILABILITY_DEF,
	);
	const unavailable = preview.availability !== "AVAILABLE";

	return (
		<>
			<LevelHeader
				nested={nested}
				path={path}
				current={LEVEL_LABEL}
				mark={
					<GroupPill
						size="lg"
						slug={preview.group.slug}
						name={preview.group.definition?.name}
						icon={preview.group.definition?.icon}
						color={preview.group.definition?.color}
					/>
				}
				title={preview.definition.name}
				chips={availability.badged && <StatusBadge def={availability} />}
				description={
					<WorkTypeLabel
						itemKind={preview.kind}
						events={definitionOptions.itemTypes.find((type) => type.kind === preview.kind)?.events}
					/>
				}
			/>

			<DrawerBody className="space-y-6">
				<AlertRegion>
					{action === "stale" && (
						<Alert variant="warning">
							<CircleAlert />
							<AlertTitle>The catalog changed while you were reading</AlertTitle>
							<AlertDescription>
								This is the current definition and outcome. Nothing was added.
							</AlertDescription>
						</Alert>
					)}
				</AlertRegion>
				{unavailable && (
					<Alert variant="warning">
						<CircleAlert />
						<AlertTitle>{availability.label}</AlertTitle>
						<AlertDescription>{availability.description}</AlertDescription>
					</Alert>
				)}

				<WorkspacePracticeDefinitionPreview
					slug={preview.slug}
					kind={preview.kind}
					definition={preview.definition}
					workflowPackage={preview.workflowPackage ?? null}
					options={definitionOptions}
				/>

				{!unavailable && (
					<>
						<Separator />
						<Section size="sm" title="Adding this practice will">
							<ItemGroup className="gap-2">
								<Item variant="muted" size="sm" role="listitem">
									<ItemMedia variant="icon">
										<Copy />
									</ItemMedia>
									<ItemContent>
										<ItemTitle>Create a copy this workspace owns</ItemTitle>
										<ItemDescription>
											Edit it freely. Later catalog changes do not change your copy unless you
											accept them, and your edits never reach the catalog.
										</ItemDescription>
									</ItemContent>
								</Item>
								<GroupOutcome preview={preview} />
								<FeedbackModeOutcome preview={preview} />
							</ItemGroup>
						</Section>
					</>
				)}

				<Accordion aria-label="Catalog provenance">
					<AccordionItem value="catalog-details">
						<AccordionTrigger>Catalog details</AccordionTrigger>
						<AccordionContent>
							<DescriptionList>
								<DescriptionListRow label="Source">
									<code>{preview.slug}</code>
								</DescriptionListRow>
								<DescriptionListRow label="Catalog version">
									<code className="break-all">{preview.offeredDigest}</code>
								</DescriptionListRow>
							</DescriptionList>
						</AccordionContent>
					</AccordionItem>
				</Accordion>
			</DrawerBody>

			<DrawerFooter>
				{unavailable ? (
					<DetailStackLink
						entry={{ kind: "practice", id: preview.slug }}
						className={cn(buttonVariants(), "w-full sm:w-auto")}
					>
						Open workspace practice
					</DetailStackLink>
				) : (
					<Button
						onClick={() => onAdopt(preview)}
						disabled={action === "adding"}
						className="w-full sm:w-auto"
					>
						<ShieldCheck /> {action === "adding" ? "Adding…" : "Add practice"}
					</Button>
				)}
			</DrawerFooter>
		</>
	);
}

/**
 * A level that has not resolved still owes the drawer a title. UI SDK does not enforce one: with no
 * title it names the panel after the trigger that opened it, and a drawer opened from code has none,
 * so the panel renders silently with no accessible name. The failure surfaces only in an axe run, or
 * in a screen reader announcing an unnamed dialog.
 */
function PracticeAdoptionPlaceholder({
	state,
	nested,
	path,
}: {
	state: Extract<PracticeAdoptionState, { status: "loading" } | { status: "error" }>;
	nested?: boolean;
	path: LevelPath;
}) {
	return (
		<>
			<LevelHeader
				nested={nested}
				path={path}
				current={LEVEL_LABEL}
				loading={state.status === "loading"}
			/>
			<DrawerBody>
				{state.status === "loading" ? (
					<PracticeDefinitionSkeleton />
				) : (
					<QueryErrorAlert
						error={state.error}
						title="We could not load the adoption preview"
						pending={state.pending}
						onRetry={state.onRetry}
					/>
				)}
			</DrawerBody>
		</>
	);
}

function GroupOutcome({ preview }: { preview: PracticeAdoptionPreview }) {
	return (
		<Item variant="muted" size="sm" role="listitem">
			<ItemMedia variant="icon">
				<GroupPill
					size="sm"
					slug={preview.group.slug}
					name={preview.group.definition?.name}
					icon={preview.group.definition?.icon}
					color={preview.group.definition?.color}
				/>
			</ItemMedia>
			<ItemContent>
				<ItemTitle>{groupTitle(preview)}</ItemTitle>
				{hasText(preview.group.definition?.description) && (
					<ItemDescription>{preview.group.definition.description}</ItemDescription>
				)}
			</ItemContent>
		</Item>
	);
}

function FeedbackModeOutcome({ preview }: { preview: PracticeAdoptionPreview }) {
	// The adopted practice sets no mode of its own. It follows its group, or else the workspace.
	const follows =
		preview.inheritedFeedbackModeSource === "GROUP"
			? (preview.group.definition?.name ?? "its group")
			: WORKSPACE_DEFAULT_SOURCE;
	const postsNothing =
		preview.inheritedFeedbackMode === "AUTOMATIC" && !preview.inheritedWorkCopyEnabled;
	return (
		<Item variant="muted" size="sm" role="listitem">
			<ItemContent>
				<ItemTitle className="flex flex-wrap items-center gap-2">
					<FeedbackModeBadge feedbackMode={preview.inheritedFeedbackMode} />
					<span className="text-xs font-normal text-muted-foreground">Follows {follows}</span>
				</ItemTitle>
				<ItemDescription>
					{postsNothing
						? AUTOMATIC_WORK_COPY_OFF_DESCRIPTION
						: FEEDBACK_MODE_DESCRIPTIONS[preview.inheritedFeedbackMode]}
				</ItemDescription>
			</ItemContent>
		</Item>
	);
}

function groupTitle(preview: PracticeAdoptionPreview): string {
	if (preview.group.disposition === "UNASSIGNED") {
		return "Stay unassigned";
	}
	const name = preview.group.definition?.name ?? preview.group.slug ?? "catalog group";
	if (preview.group.disposition === "REUSE_EXISTING_GROUP") {
		return `Join “${name}”`;
	}
	return `Create “${name}”`;
}
