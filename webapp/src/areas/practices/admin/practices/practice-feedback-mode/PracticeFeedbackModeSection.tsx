import { Link } from "@tanstack/react-router";
import { cn } from "cn";
import { useState } from "react";
import type {
	FeedbackModeAssignment,
	FeedbackModeRollup,
	FeedbackSettings,
	Practice,
	PracticeGroup,
	PracticeSettings,
	UpdateFeedbackSettingsRequest,
} from "@/api/types.gen";
import {
	type BulkReviewer,
	MAX_REASON_LENGTH,
	PEOPLE_REASON_HINT,
} from "@/areas/practices/admin/practice-editor/reviewed-by";
import { PracticeTreeSkeleton } from "@/areas/practices/admin/practices/PracticeSkeletons";
import { WorkspaceFeedbackSendingSettings } from "@/areas/practices/admin/practices/WorkspaceFeedbackSendingSettings";
import { PRACTICE_STATE_DEFS } from "@/areas/practices/vocabulary/practice-state-defs";
import { WorkTypeLabel } from "@/areas/practices/vocabulary/WorkTypeLabel";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { SettingGroup, SettingRow, SettingSwitch } from "@/components/patterns/forms/SettingGroup";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { FEEDBACK_MODE_DEFS } from "@/components/practice-vocabulary/feedback-mode-defs";
import { practiceSetupLevel } from "@/components/practice-vocabulary/practice-setup-address";
import { PracticeDetailHoverCard } from "@/components/practice-vocabulary/PracticeDetailHoverCard";
import {
	REVIEWED_BY_LABELS,
	REVIEWED_BY_ORDER,
	REVIEWED_BY_DESCRIPTIONS,
} from "@/components/practice-vocabulary/reviewed-by-defs";
import {
	Accordion,
	AccordionContent,
	AccordionItem,
	AccordionTrigger,
} from "@/components/ui/accordion";
import {
	AlertDialog,
	AlertDialogAction,
	AlertDialogCancel,
	AlertDialogContent,
	AlertDialogDescription,
	AlertDialogFooter,
	AlertDialogHeader,
	AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { ButtonGroup } from "@/components/ui/button-group";
import { Checkbox } from "@/components/ui/checkbox";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuGroup,
	DropdownMenuItem,
	DropdownMenuLabel,
	DropdownMenuSeparator,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { Field, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemMedia,
	ItemTitle,
} from "@/components/ui/item";
import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";
import { currentDefinition } from "@/lib/practice-definition";
import {
	FEEDBACK_MODE_LABELS,
	FEEDBACK_MODE_ORDER,
	type FeedbackMode,
	type FeedbackModeLevel,
	feedbackModeCounts,
	feedbackModeDistributionSentence,
	feedbackModeSourceOf,
	feedbackModeSourceSentence,
	workCopyOffSentence,
	WORKSPACE_DEFAULT_SOURCE,
} from "@/lib/practice-feedback-mode";
import { FeedbackModeLadder } from "./FeedbackModeLadder";
import {
	countOverrides,
	type FeedbackModeGroup,
	groupPracticesByGroup,
	isOverridden,
	practiceName,
	reviewedByHephaestus,
	groupWorkCopy,
	practiceWorkCopy,
	WORK_COPY_LOCK_REASONS,
	workspaceWorkCopy,
	type WorkCopyState,
} from "./practice-feedback-mode-model";
import { WorkCopySwitch } from "./WorkCopySwitch";

// Wide enough for the longest mode name whole in a third of it.
const DECISION_COLUMN = "sm:w-96";

const GROUP_GRID = "sm:grid-cols-[minmax(0,1fr)_24rem]";

const ROW_GRID = "grid-cols-[auto_minmax(0,1fr)] sm:grid-cols-[auto_minmax(0,1fr)_24rem]";

type AutomaticPromotion =
	| { scope: "workspace" }
	| { scope: "group"; slug: string; name: string }
	| { scope: "practice"; slug: string; name: string }
	| { scope: "bulk"; slugs: string[] };

export interface PracticeFeedbackModePendingState {
	workspaceDefault: boolean;
	sending: boolean;
	groupSlugs: ReadonlySet<string>;
	practiceSlugs: ReadonlySet<string>;
	bulk: { done: number; total: number } | null;
}

/**
 * The practice list loads apart from the workspace settings above it, so a failed or slow list
 * never takes the workspace default or pause and resume with it.
 */
export type FeedbackModeTreeState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| {
			status: "ready";
			rollup: FeedbackModeRollup;
			groups: PracticeGroup[];
			practices: Practice[];
	  };

export interface PracticeFeedbackModeSectionProps {
	workspaceSlug: string;
	practiceSettings: PracticeSettings;
	feedbackSettings: FeedbackSettings;
	tree: FeedbackModeTreeState;
	pending: PracticeFeedbackModePendingState;
	overridesOnly: boolean;
	onOverridesOnlyChange: (next: boolean) => void;
	onSetWorkspaceDefault: (feedbackMode: FeedbackMode) => void;
	onClearWorkspaceDefault: () => void;
	onSetWorkspaceWorkCopy: (enabled: boolean) => void;
	onSetSending: (update: UpdateFeedbackSettingsRequest) => void;
	onSetGroupFeedbackMode: (groupSlug: string, feedbackMode: FeedbackMode) => void;
	onClearGroupFeedbackMode: (groupSlug: string) => void;
	/** Saves the mode that the group shows now, with its own choice of posting on the work. */
	onSetGroupWorkCopy: (group: PracticeGroup, enabled: boolean) => void;
	onSetPracticeFeedbackMode: (practiceSlug: string, feedbackMode: FeedbackMode) => void;
	onClearPracticeFeedbackMode: (practiceSlug: string) => void;
	onSetPracticeWorkCopy: (practice: Practice, enabled: boolean) => void;
	/** `null` makes every selected practice inherit again. */
	onBulkSetFeedbackMode: (practiceSlugs: string[], feedbackMode: FeedbackMode | null) => void;
	/** Each selected practice keeps its reads, script and scan, unused unless Hephaestus reviews it. */
	onBulkSetReviewer: (practiceSlugs: string[], reviewer: BulkReviewer) => void;
}

/** The Feedback mode tab in Review settings. The workspace default applies until a group or practice overrides it. */
export function PracticeFeedbackModeSection({
	workspaceSlug,
	practiceSettings,
	feedbackSettings,
	tree,
	pending,
	overridesOnly,
	onOverridesOnlyChange,
	onSetWorkspaceDefault,
	onClearWorkspaceDefault,
	onSetWorkspaceWorkCopy,
	onSetSending,
	onSetGroupFeedbackMode,
	onClearGroupFeedbackMode,
	onSetGroupWorkCopy,
	onSetPracticeFeedbackMode,
	onClearPracticeFeedbackMode,
	onSetPracticeWorkCopy,
	onBulkSetFeedbackMode,
	onBulkSetReviewer,
}: PracticeFeedbackModeSectionProps) {
	const [selected, setSelected] = useState<ReadonlySet<string>>(new Set());
	const [peopleReason, setPeopleReason] = useState<{ slugs: string[]; reason: string } | null>(
		null,
	);
	const [openGroups, setOpenGroups] = useState<string[]>();
	const [automaticPromotion, setAutomaticPromotion] = useState<AutomaticPromotion | null>(null);

	const buckets =
		tree.status === "ready"
			? groupPracticesByGroup(tree.groups, tree.practices, { overridesOnly })
			: [];
	const workspaceCopy = workspaceWorkCopy(practiceSettings);
	// A group's own override is visible in its row. Open the groups that hide practice overrides.
	const openValue = overridesOnly
		? buckets.map((bucket) => bucket.key)
		: (openGroups ??
			buckets.filter((bucket) => bucket.overriddenCount > 0).map((bucket) => bucket.key));

	const shownSlugs = new Set(
		buckets.flatMap((bucket) => bucket.practices.map((practice) => practice.slug)),
	);
	const actionable = [...selected].filter((slug) => shownSlugs.has(slug));

	const select = (slugs: readonly string[], checked: boolean) => {
		setSelected((current) => {
			const next = new Set(current);
			for (const slug of slugs) {
				if (checked) {
					next.add(slug);
				} else {
					next.delete(slug);
				}
			}
			return next;
		});
	};

	return (
		<div className="space-y-6">
			<AlertDialog
				open={peopleReason !== null}
				onOpenChange={(open) => {
					if (!open) {
						setPeopleReason(null);
					}
				}}
			>
				<AlertDialogContent>
					<AlertDialogHeader>
						<AlertDialogTitle>Let people review these practices?</AlertDialogTitle>
						<AlertDialogDescription>
							No automated review runs for {peopleReason?.slugs.length ?? 0}{" "}
							{peopleReason?.slugs.length === 1 ? "practice" : "practices"}. Each keeps its read
							sources so Hephaestus can review it again later.
						</AlertDialogDescription>
					</AlertDialogHeader>
					<form
						className="grid gap-4"
						onSubmit={(event) => {
							event.preventDefault();
							if (peopleReason !== null && peopleReason.reason.trim() !== "") {
								onBulkSetReviewer(peopleReason.slugs, {
									by: "PEOPLE",
									reason: peopleReason.reason,
								});
								setPeopleReason(null);
							}
						}}
					>
						<Field>
							<FieldLabel>Why do people review them? *</FieldLabel>
							<Input
								required
								value={peopleReason?.reason ?? ""}
								maxLength={MAX_REASON_LENGTH}
								onChange={(event) =>
									setPeopleReason((current) =>
										current === null ? current : { ...current, reason: event.target.value },
									)
								}
							/>
							<FieldDescription>
								{PEOPLE_REASON_HINT} Every selected practice records this reason.
							</FieldDescription>
						</Field>
						<AlertDialogFooter>
							<AlertDialogCancel>Cancel</AlertDialogCancel>
							<AlertDialogAction
								type="submit"
								disabled={peopleReason === null || peopleReason.reason.trim() === ""}
							>
								Let people review them
							</AlertDialogAction>
						</AlertDialogFooter>
					</form>
				</AlertDialogContent>
			</AlertDialog>
			<ConfirmDialog
				subject={automaticPromotion}
				onClose={() => setAutomaticPromotion(null)}
				title={() => "Send feedback automatically?"}
				description={(promotion) =>
					`Set ${automaticPromotionLabel(promotion)} to Automatic. New feedback that passes all checks can then reach practice pages and conversations. A copy appears on the work only while Post on the work is on.`
				}
				confirmVariant="default"
				confirmLabel="Send automatically"
				onConfirm={(promotion) =>
					applyAutomaticPromotion(promotion, {
						onSetWorkspaceDefault,
						onSetGroupFeedbackMode,
						onSetPracticeFeedbackMode,
						onBulkSetFeedbackMode,
					})
				}
			/>
			<WorkspaceFeedbackSettings
				settings={practiceSettings}
				pending={pending.workspaceDefault}
				onSetWorkspaceDefault={(feedbackMode) => {
					if (feedbackMode === "AUTOMATIC") {
						setAutomaticPromotion({ scope: "workspace" });
						return;
					}
					onSetWorkspaceDefault(feedbackMode);
				}}
				onClearWorkspaceDefault={onClearWorkspaceDefault}
				onSetWorkspaceWorkCopy={onSetWorkspaceWorkCopy}
			/>
			<WorkspaceFeedbackSendingSettings
				settings={feedbackSettings}
				pending={pending.sending}
				onSet={onSetSending}
			/>
			{tree.status === "loading" && <PracticeTreeSkeleton groups={3} practicesPerGroup={3} />}
			{tree.status === "error" && (
				<QueryErrorAlert
					error={tree.error}
					title="We could not load the practices"
					pending={tree.pending}
					onRetry={tree.onRetry}
				/>
			)}
			{tree.status === "ready" && (
				<>
					<div className="sticky top-0 z-20 space-y-3 border-b bg-background/95 py-3 backdrop-blur supports-backdrop-filter:bg-background/80">
						<div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
							<FeedbackModeSummary
								workspaceSlug={workspaceSlug}
								counts={feedbackModeCounts(tree.rollup)}
								workCopyOff={tree.rollup.automaticWorkCopyOff}
								overrides={countOverrides(tree.groups, tree.practices)}
							/>
							<ScopeFilter value={overridesOnly} onChange={onOverridesOnlyChange} />
						</div>
						<BulkActionBar
							count={actionable.length}
							bulk={pending.bulk}
							onSet={(feedbackMode) => {
								if (feedbackMode === "AUTOMATIC") {
									setAutomaticPromotion({ scope: "bulk", slugs: actionable });
									return;
								}
								onBulkSetFeedbackMode(actionable, feedbackMode);
							}}
							onSetReviewer={(by) => {
								if (by === "PEOPLE") {
									setPeopleReason({ slugs: actionable, reason: "" });
									return;
								}
								onBulkSetReviewer(actionable, { by });
							}}
							onClear={() => setSelected(new Set())}
						/>
					</div>

					{buckets.length === 0 ? (
						<EmptyState
							title={overridesOnly ? "Nothing was set by hand" : "No practices yet"}
							description={
								overridesOnly
									? "Every group and practice follows the workspace default above. Turn off the filter to see them."
									: "Add practices in Practice setup, then choose how their feedback is sent."
							}
						/>
					) : (
						<Accordion value={openValue} onValueChange={setOpenGroups}>
							{buckets.map((bucket) => (
								<GroupSection
									key={bucket.key}
									workspaceSlug={workspaceSlug}
									bucket={bucket}
									pending={pending}
									selected={selected}
									onSelect={select}
									onSetGroupFeedbackMode={(groupSlug, feedbackMode) => {
										if (feedbackMode === "AUTOMATIC") {
											setAutomaticPromotion({ scope: "group", slug: groupSlug, name: bucket.name });
											return;
										}
										onSetGroupFeedbackMode(groupSlug, feedbackMode);
									}}
									onClearGroupFeedbackMode={onClearGroupFeedbackMode}
									workspaceWorkCopy={workspaceCopy}
									onSetGroupWorkCopy={onSetGroupWorkCopy}
									onSetPracticeWorkCopy={onSetPracticeWorkCopy}
									onSetPracticeFeedbackMode={(practice, feedbackMode) => {
										if (feedbackMode === "AUTOMATIC") {
											setAutomaticPromotion({
												scope: "practice",
												slug: practice.slug,
												name: practiceName(practice),
											});
											return;
										}
										onSetPracticeFeedbackMode(practice.slug, feedbackMode);
									}}
									onClearPracticeFeedbackMode={onClearPracticeFeedbackMode}
									onResetPractices={(slugs) => onBulkSetFeedbackMode(slugs, null)}
								/>
							))}
						</Accordion>
					)}
				</>
			)}
		</div>
	);
}

function automaticPromotionLabel(promotion: AutomaticPromotion): string {
	if (promotion.scope === "workspace") {
		return "the workspace default";
	}
	if (promotion.scope === "group") {
		return `the ${promotion.name} group`;
	}
	if (promotion.scope === "practice") {
		return promotion.name;
	}
	return `${promotion.slugs.length} selected ${promotion.slugs.length === 1 ? "practice" : "practices"}`;
}

function applyAutomaticPromotion(
	promotion: AutomaticPromotion,
	actions: Pick<
		PracticeFeedbackModeSectionProps,
		| "onSetWorkspaceDefault"
		| "onSetGroupFeedbackMode"
		| "onSetPracticeFeedbackMode"
		| "onBulkSetFeedbackMode"
	>,
) {
	switch (promotion.scope) {
		case "workspace": {
			actions.onSetWorkspaceDefault("AUTOMATIC");
			return;
		}
		case "group": {
			actions.onSetGroupFeedbackMode(promotion.slug, "AUTOMATIC");
			return;
		}
		case "practice": {
			actions.onSetPracticeFeedbackMode(promotion.slug, "AUTOMATIC");
			return;
		}
		case "bulk": {
			actions.onBulkSetFeedbackMode(promotion.slugs, "AUTOMATIC");
		}
	}
}

function WorkspaceFeedbackSettings({
	settings,
	pending,
	onSetWorkspaceDefault,
	onClearWorkspaceDefault,
	onSetWorkspaceWorkCopy,
}: {
	settings: PracticeSettings;
	pending: boolean;
	onSetWorkspaceDefault: (feedbackMode: FeedbackMode) => void;
	onClearWorkspaceDefault: () => void;
	onSetWorkspaceWorkCopy: (enabled: boolean) => void;
}) {
	const workCopy = workspaceWorkCopy(settings);
	const chosen = settings.defaultFeedbackModeOverride !== null;

	return (
		<SettingGroup title="Workspace default">
			<SettingRow
				label="Feedback mode"
				description={
					<>
						Automatic sends feedback to practice pages and conversations. Off keeps reviews running
						without sending feedback.
						<DecisionNote
							follows={
								chosen
									? null
									: `Not chosen yet, so ${FEEDBACK_MODE_LABELS[settings.defaultFeedbackMode]} applies.`
							}
							resetLabel="Use the default feedback mode for the workspace"
							disabled={pending}
							onClear={onClearWorkspaceDefault}
						/>
					</>
				}
			>
				<SegmentedControl<FeedbackMode>
					aria-label="Workspace feedback mode"
					data-agent-confirm="Changes how feedback reaches developers for every practice in this workspace that follows the workspace."
					value={settings.defaultFeedbackMode}
					disabled={pending}
					onValueChange={(next, details) => {
						details.cancel();
						if (next !== null && next !== settings.defaultFeedbackMode) {
							onSetWorkspaceDefault(next);
						}
					}}
				>
					{FEEDBACK_MODE_ORDER.map((mode) => (
						<SegmentedControlItem key={mode} value={mode}>
							{FEEDBACK_MODE_LABELS[mode]}
						</SegmentedControlItem>
					))}
				</SegmentedControl>
			</SettingRow>
			<SettingSwitch
				label="Post on the work for the workspace"
				data-agent-confirm="Lets Hephaestus post a copy of its feedback on the work, for every practice in this workspace that does not turn it off."
				checked={workCopy.allowed && workCopy.lock === null}
				disabled={workCopy.lock !== null}
				description={
					workCopy.lock === null
						? "Each practice can turn off its own copy."
						: WORK_COPY_LOCK_REASONS[workCopy.lock]
				}
				pending={pending}
				onChange={onSetWorkspaceWorkCopy}
			/>
		</SettingGroup>
	);
}

function FeedbackModeSummary({
	workspaceSlug,
	counts,
	workCopyOff,
	overrides,
}: {
	workspaceSlug: string;
	counts: Record<FeedbackMode, number>;
	workCopyOff: number;
	overrides: { practices: number; groups: number };
}) {
	const byHand = byHandSentence(overrides);
	const copyOff = workCopyOffSentence(workCopyOff);
	return (
		<p className="min-w-0 text-sm text-muted-foreground" aria-live="polite" aria-atomic="true">
			<Link
				to="/w/$workspaceSlug/admin/practices"
				params={{ workspaceSlug }}
				className="text-foreground underline-offset-4 hover:underline"
			>
				{feedbackModeDistributionSentence(counts)}
			</Link>
			{copyOff === "" ? "" : ` ${copyOff}`}
			{byHand === "" ? "" : ` ${byHand}`}
		</p>
	);
}

function byHandSentence(overrides: { practices: number; groups: number }): string {
	const parts: string[] = [];
	if (overrides.practices > 0) {
		parts.push(`${overrides.practices} ${overrides.practices === 1 ? "practice" : "practices"}`);
	}
	if (overrides.groups > 0) {
		parts.push(`${overrides.groups} ${overrides.groups === 1 ? "group" : "groups"}`);
	}
	return parts.length === 0 ? "" : `${parts.join(" and ")} set by hand.`;
}

function ScopeFilter({ value, onChange }: { value: boolean; onChange: (next: boolean) => void }) {
	return (
		<SegmentedControl
			aria-label="Filter practices"
			value={value ? "OVERRIDES" : "ALL"}
			onValueChange={(next) => {
				if (next !== null) {
					onChange(next === "OVERRIDES");
				}
			}}
		>
			<SegmentedControlItem value="ALL">All</SegmentedControlItem>
			<SegmentedControlItem value="OVERRIDES">Set by hand</SegmentedControlItem>
		</SegmentedControl>
	);
}

function BulkActionBar({
	count,
	bulk,
	onSet,
	onSetReviewer,
	onClear,
}: {
	count: number;
	bulk: { done: number; total: number } | null;
	onSet: (feedbackMode: FeedbackMode | null) => void;
	onSetReviewer: (by: BulkReviewer["by"]) => void;
	onClear: () => void;
}) {
	if (count === 0 && bulk === null) {
		return null;
	}

	return (
		<Item variant="muted" size="sm" role="group" aria-label="Selected practices">
			<ItemContent>
				<ItemTitle aria-live="polite" aria-atomic="true" className="font-normal">
					{bulk
						? `Changing ${bulk.done} of ${bulk.total}…`
						: `${count} ${count === 1 ? "practice" : "practices"} selected`}
				</ItemTitle>
			</ItemContent>
			<ItemActions>
				<ButtonGroup>
					<DropdownMenu>
						<DropdownMenuTrigger
							render={
								<Button size="sm" variant="outline" disabled={bulk !== null || count === 0}>
									Change selected practices
								</Button>
							}
						/>
						<DropdownMenuContent align="end">
							<DropdownMenuGroup>
								<DropdownMenuLabel>Feedback mode</DropdownMenuLabel>
								{FEEDBACK_MODE_ORDER.map((feedbackMode) => {
									const { icon: Icon, label } = FEEDBACK_MODE_DEFS[feedbackMode];
									return (
										<DropdownMenuItem key={feedbackMode} onSelect={() => onSet(feedbackMode)}>
											<Icon aria-hidden />
											{label}
										</DropdownMenuItem>
									);
								})}
							</DropdownMenuGroup>
							<DropdownMenuSeparator />
							<DropdownMenuItem onSelect={() => onSet(null)}>
								Use the inherited feedback mode
							</DropdownMenuItem>
							<DropdownMenuSeparator />
							<DropdownMenuGroup>
								<DropdownMenuLabel>Reviewed by</DropdownMenuLabel>
								{REVIEWED_BY_ORDER.map((by) => (
									<DropdownMenuItem key={by} onSelect={() => onSetReviewer(by)}>
										{REVIEWED_BY_LABELS[by]}
									</DropdownMenuItem>
								))}
							</DropdownMenuGroup>
						</DropdownMenuContent>
					</DropdownMenu>
					<Button size="sm" variant="outline" disabled={bulk !== null} onClick={onClear}>
						Clear selection
					</Button>
				</ButtonGroup>
			</ItemActions>
		</Item>
	);
}

function GroupSection({
	workspaceSlug,
	bucket,
	pending,
	selected,
	onSelect,
	onSetGroupFeedbackMode,
	onClearGroupFeedbackMode,
	workspaceWorkCopy: workspaceCopy,
	onSetGroupWorkCopy,
	onSetPracticeWorkCopy,
	onSetPracticeFeedbackMode,
	onClearPracticeFeedbackMode,
	onResetPractices,
}: {
	workspaceSlug: string;
	bucket: FeedbackModeGroup;
	pending: PracticeFeedbackModePendingState;
	selected: ReadonlySet<string>;
	onSelect: (slugs: readonly string[], checked: boolean) => void;
	onSetGroupFeedbackMode: (groupSlug: string, feedbackMode: FeedbackMode) => void;
	onClearGroupFeedbackMode: (groupSlug: string) => void;
	workspaceWorkCopy: WorkCopyState;
	onSetGroupWorkCopy: (group: PracticeGroup, enabled: boolean) => void;
	onSetPracticeWorkCopy: (practice: Practice, enabled: boolean) => void;
	onSetPracticeFeedbackMode: (practice: Practice, feedbackMode: FeedbackMode) => void;
	onClearPracticeFeedbackMode: (practiceSlug: string) => void;
	onResetPractices: (practiceSlugs: string[]) => void;
}) {
	const { group } = bucket;
	// Every practice holds its own mode, so the setting this group shows reaches none of them.
	const allSetByHand =
		bucket.totalPractices > 0 && bucket.overriddenCount === bucket.totalPractices;
	const following = bucket.totalPractices - bucket.overriddenCount;
	const groupFollows =
		group === null ? null : inheritedSentenceOrNull(group.feedbackMode, "GROUP", null);
	const setByHandNote = allSetByHand ? (
		<AllSetByHandNote
			count={bucket.totalPractices}
			setting={group === null ? "the workspace default" : "this group setting"}
			name={bucket.name}
			disabled={pending.bulk !== null}
			onReset={() => onResetPractices(bucket.practices.map((practice) => practice.slug))}
		/>
	) : undefined;
	const groupPending = group !== null && pending.groupSlugs.has(group.slug);
	const groupCopy = group === null ? null : groupWorkCopy(group, workspaceCopy);
	const slugs = bucket.practices.map((practice) => practice.slug);
	const allSelected = slugs.length > 0 && slugs.every((slug) => selected.has(slug));

	return (
		<AccordionItem value={bucket.key} className="scroll-mt-24">
			<div className={cn("grid gap-2 py-1 sm:items-center sm:gap-4", GROUP_GRID)}>
				<AccordionTrigger>
					<span className="flex min-w-0 flex-col gap-1">
						<span className="flex flex-wrap items-center gap-2">
							<span className="break-words">{bucket.name}</span>
							{bucket.overriddenCount > 0 && (
								<Badge variant="outline">{bucket.overriddenCount} set by hand</Badge>
							)}
						</span>
						<span className="text-xs font-normal text-muted-foreground">
							{bucket.totalPractices > 0 && (
								<>
									{following} {following === 1 ? "follows" : "follow"}{" "}
									{group === null ? "the default" : "the group"}.{" "}
								</>
							)}
							{feedbackModeDistributionSentence(bucket.counts)}
						</span>
					</span>
				</AccordionTrigger>
				{group === null ? (
					<div className={cn("min-w-0", DECISION_COLUMN)}>
						{setByHandNote ?? (
							<span className="text-xs text-muted-foreground">Follows the workspace default</span>
						)}
					</div>
				) : (
					<div className={cn("min-w-0 space-y-1", DECISION_COLUMN)}>
						<FeedbackModeLadder
							className="grid-cols-2"
							label={`Feedback mode for ${bucket.name}`}
							confirm={`Changes how feedback reaches developers for the practices in ${bucket.name}.`}
							value={group.feedbackMode.effective}
							muted={!isOverridden(group.feedbackMode, "GROUP")}
							disabled={groupPending}
							onChange={(feedbackMode) => onSetGroupFeedbackMode(group.slug, feedbackMode)}
						/>
						{/* "Follows the workspace default" would read as effective here; the note says why it is not. */}
						{!(allSetByHand && groupFollows !== null) && (
							<DecisionNote
								follows={groupFollows}
								resetLabel={`Use the default feedback mode for ${bucket.name}`}
								disabled={groupPending}
								onClear={() => onClearGroupFeedbackMode(group.slug)}
							/>
						)}
						{groupCopy !== null && (
							<WorkCopySwitch
								label={`Post on the work for ${bucket.name}`}
								confirm={`Lets Hephaestus post a copy of its feedback on the work for the practices in ${bucket.name}.`}
								checked={groupCopy.allowed}
								alsoSets={alsoSetsSentence(bucket.name, group.feedbackMode, "GROUP", null)}
								lockedBecause={
									groupCopy.lock === null ? null : WORK_COPY_LOCK_REASONS[groupCopy.lock]
								}
								pending={groupPending}
								onChange={(enabled) => onSetGroupWorkCopy(group, enabled)}
							/>
						)}
						{setByHandNote}
						{group.feedbackMode.effective === "OFF" && <OffNote />}
					</div>
				)}
			</div>
			<AccordionContent className="pb-3">
				{bucket.practices.length === 0 ? (
					<p className="py-2 text-sm text-muted-foreground">
						{bucket.totalPractices === 0
							? "No practices here"
							: "No practices here were set by hand"}
					</p>
				) : (
					<>
						<Button
							variant="link"
							size="inline"
							className="text-xs"
							aria-label={`${allSelected ? "Deselect" : "Select"} all ${slugs.length} ${slugs.length === 1 ? "practice" : "practices"} in ${bucket.name}`}
							onClick={() => onSelect(slugs, !allSelected)}
						>
							{allSelected ? "Deselect" : "Select"} all {slugs.length}
						</Button>
						<ul className="mt-2 border-t">
							{bucket.practices.map((practice) => (
								<PracticeFeedbackModeRow
									key={practice.slug}
									workspaceSlug={workspaceSlug}
									practice={practice}
									groupName={group === null ? null : bucket.name}
									pending={pending.practiceSlugs.has(practice.slug)}
									selected={selected.has(practice.slug)}
									onSelect={onSelect}
									workCopy={practiceWorkCopy(practice, workspaceCopy, groupCopy)}
									onSetWorkCopy={onSetPracticeWorkCopy}
									onSetFeedbackMode={onSetPracticeFeedbackMode}
									onClearFeedbackMode={onClearPracticeFeedbackMode}
								/>
							))}
						</ul>
					</>
				)}
			</AccordionContent>
		</AccordionItem>
	);
}

function PracticeFeedbackModeRow({
	workspaceSlug,
	practice,
	groupName,
	pending,
	selected,
	workCopy,
	onSelect,
	onSetWorkCopy,
	onSetFeedbackMode,
	onClearFeedbackMode,
}: {
	workspaceSlug: string;
	practice: Practice;
	groupName: string | null;
	pending: boolean;
	selected: boolean;
	workCopy: WorkCopyState;
	onSelect: (slugs: readonly string[], checked: boolean) => void;
	onSetWorkCopy: (practice: Practice, enabled: boolean) => void;
	onSetFeedbackMode: (practice: Practice, feedbackMode: FeedbackMode) => void;
	onClearFeedbackMode: (practiceSlug: string) => void;
}) {
	const name = practiceName(practice);

	return (
		<Item
			render={<li />}
			variant="row"
			className={cn("grid items-start gap-2 px-0 py-3 sm:gap-4", ROW_GRID)}
		>
			<ItemMedia>
				<Checkbox
					checked={selected}
					aria-label={`Select ${name}`}
					onCheckedChange={(checked) => onSelect([practice.slug], checked)}
				/>
			</ItemMedia>
			<ItemContent className="min-w-0 gap-0.5">
				<ItemTitle className="w-full min-w-0">
					<PracticeDetailHoverCard practice={practice}>
						<Link
							to="/w/$workspaceSlug/admin/practices"
							params={{ workspaceSlug }}
							search={detailSearch(practiceSetupLevel(practice.slug))}
							className="rounded-sm break-words hover:underline focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-hidden"
						>
							{name}
						</Link>
					</PracticeDetailHoverCard>
				</ItemTitle>
				<ItemDescription className="flex flex-wrap items-center gap-1.5">
					<WorkTypeLabel itemKind={practice.kind} />
					{practice.state === "STOPPED" && <StatusBadge def={PRACTICE_STATE_DEFS.STOPPED} />}
				</ItemDescription>
				{!reviewedByHephaestus(practice) && <ReviewedByNote practice={practice} />}
			</ItemContent>
			<ItemActions
				className={cn(
					"col-span-2 min-w-0 flex-col items-stretch gap-1 sm:col-span-1",
					DECISION_COLUMN,
				)}
			>
				<FeedbackModeLadder
					className="grid-cols-2"
					label={`Feedback mode for ${name}`}
					confirm={`Changes how feedback reaches developers for ${name}.`}
					value={practice.feedbackMode.effective}
					muted={!isOverridden(practice.feedbackMode, "PRACTICE")}
					disabled={pending}
					onChange={(feedbackMode) => onSetFeedbackMode(practice, feedbackMode)}
				/>
				<DecisionNote
					follows={inheritedSentenceOrNull(
						practice.feedbackMode,
						"PRACTICE",
						groupName ?? WORKSPACE_DEFAULT_SOURCE,
					)}
					resetLabel={`Use the default feedback mode for ${name}`}
					disabled={pending}
					onClear={() => onClearFeedbackMode(practice.slug)}
				/>
				<WorkCopySwitch
					label={`Post on the work for ${name}`}
					confirm={`Lets Hephaestus post a copy of its feedback on the work for ${name}.`}
					checked={workCopy.allowed}
					lockedBecause={workCopy.lock === null ? null : WORK_COPY_LOCK_REASONS[workCopy.lock]}
					alsoSets={alsoSetsSentence(name, practice.feedbackMode, "PRACTICE", groupName ?? null)}
					pending={pending}
					onChange={(enabled) => onSetWorkCopy(practice, enabled)}
				/>
				{practice.feedbackMode.effective === "OFF" && <OffNote />}
			</ItemActions>
		</Item>
	);
}

/**
 * The switch of a scope that follows an inherited mode saves today's mode as its own, so the scope
 * stops following. The sentence says so.
 */
function alsoSetsSentence(
	name: string,
	assignment: FeedbackModeAssignment,
	level: FeedbackModeLevel,
	groupName: string | null,
): string | null {
	// The mode comes from the group only when the group sets one. Otherwise it is the workspace default.
	const source = feedbackModeSourceOf(assignment, level, groupName);
	return source.kind === "chosen"
		? null
		: `This also sets ${name} to ${FEEDBACK_MODE_LABELS[assignment.effective]}, so it stops following ${source.from}.`;
}

function OffNote() {
	return <p className="text-xs text-muted-foreground">Reviews continue without feedback.</p>;
}

function ReviewedByNote({ practice }: { practice: Practice }) {
	const { reviewedBy } = currentDefinition(practice);
	return (
		<p className="text-xs text-muted-foreground">
			Reviewed by: {REVIEWED_BY_LABELS[reviewedBy.by]}.{" "}
			{reviewedBy.by === "PEOPLE"
				? reviewedBy.humanReason?.description
				: REVIEWED_BY_DESCRIPTIONS.NOBODY}{" "}
			Hephaestus does not review it, which is separate from feedback mode Off.
		</p>
	);
}

// DecisionNote treats null as a local choice that can be reset.
function inheritedSentenceOrNull(
	assignment: Parameters<typeof feedbackModeSourceOf>[0],
	level: FeedbackModeLevel,
	inheritedFrom: string | null,
): string | null {
	const source = feedbackModeSourceOf(assignment, level, inheritedFrom);
	return source.kind === "inherited" ? feedbackModeSourceSentence(source) : null;
}

function AllSetByHandNote({
	count,
	setting,
	name,
	disabled,
	onReset,
}: {
	count: number;
	setting: string;
	name: string;
	disabled: boolean;
	onReset: () => void;
}) {
	return (
		<p className="text-xs text-muted-foreground">
			{count === 1 ? "Its 1 practice is" : `All ${count} practices are`} set by hand, so {setting}{" "}
			has no effect.{" "}
			<Button
				variant="link"
				size="inline"
				aria-label={`Reset them to follow it: the practices in ${name}, to ${setting}`}
				data-agent-confirm={`Resets every practice in ${name} to follow ${setting}.`}
				disabled={disabled}
				onClick={onReset}
			>
				Reset them to follow it
			</Button>
		</p>
	);
}

interface DecisionNoteProps {
	follows: string | null;
	resetLabel: string;
	disabled: boolean;
	onClear: () => void;
}

function DecisionNote({ follows, resetLabel, disabled, onClear }: DecisionNoteProps) {
	return (
		<p className="text-xs text-muted-foreground">
			{follows ?? (
				<>
					Set here.{" "}
					<Button
						variant="link"
						size="inline"
						aria-label={resetLabel}
						data-agent-confirm="Removes the feedback mode that is set here, so it follows the default again."
						disabled={disabled}
						onClick={onClear}
					>
						Use the default
					</Button>
				</>
			)}
		</p>
	);
}
