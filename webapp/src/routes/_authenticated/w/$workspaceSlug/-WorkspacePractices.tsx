import { useMutation } from "@tanstack/react-query";
import { getRouteApi, Link, useLocation, useNavigate } from "@tanstack/react-router";
import {
	CirclePauseIcon,
	ClockIcon,
	EllipsisIcon,
	ListChecksIcon,
	PackageCheckIcon,
	PlusIcon,
} from "lucide-react";
import { useState } from "react";
import { REVIEW_RANGE_DEFS } from "@/areas/reviews/admin/practice-reviews/review-range";
import type { PracticeResults } from "@/areas/reviews/practices-across-the-workspace/PracticeResultCells";
import { ExceptionStrip } from "@/components/patterns/page/ExceptionStrip";

import { setPracticeState } from "@/api/sdk.gen";
import type {
	MemberPractice,
	Practice,
	PracticeGroup,
	PracticeProposal,
	WorkspaceGroupSplit,
} from "@/api/types.gen";
import { WorkspaceCatalogOriginBadge } from "@/areas/practices/admin/practices/WorkspaceCatalogOriginBadge";
import { useBulkReviewerChange } from "@/areas/practices/hooks/use-bulk-reviewer-change";
import { PRACTICE_TRIAL_STATE_DEFS } from "@/areas/practices/vocabulary/practice-trial-state-defs";
import { practiceReviewPeriod } from "@/areas/reviews/admin/practice-reviews/PracticeReviewPeriods";
import {
	type PracticeListGroup,
	WorkspacePracticeList,
} from "@/areas/reviews/practices-across-the-workspace/WorkspacePracticeList";
import { detailStackKey } from "@/components/patterns/details/drawer/detail-stack";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { ManageButton } from "@/components/patterns/page/ManagePage";
import { EditList } from "@/components/patterns/results/EditList";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor, type StatusDef } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { REVIEWED_BY_LABELS } from "@/components/practice-vocabulary/reviewed-by-defs";
import { Button } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { InlineLink } from "@/components/ui/inline-link";
import { Select, SelectContent, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Textarea } from "@/components/ui/textarea";
import { Toggle } from "@/components/ui/toggle";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { itemKindLabel } from "@/lib/item-kinds";
import { combinePanelStates, queryLoadState } from "@/lib/panel-state";
import { FEEDBACK_MODE_LABELS } from "@/lib/practice-feedback-mode";
import { isProblemType } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { toast } from "@/lib/toast";
import { InlineAdminPasskey } from "@/routes/-InlineAdminPasskey";
import { inlinePasskey } from "@/runtime/auth/passkey-challenge";
import type { PracticesSearch } from "./-practices-search";

import { PracticeMoveControl, usePracticeListGroups } from "./-PracticeListGroups";
import { usePracticeSendingBatch } from "./-PracticeSendingBatch";
import { usePracticeListReads, usePracticeActivity } from "./-workspace-practices-reads";
import { WorkspacePracticeComparison } from "./-WorkspacePracticeComparison";
import { useRefreshPractices } from "./admin/practices/-refresh-practices";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/practices");

const DECISIONS = {
	stopped: {
		label: "Stopped",
		badgeVariant: "outline",
		icon: CirclePauseIcon,
		description: "This practice is stopped.",
	},
	update: {
		label: "Update",
		badgeVariant: "secondary",
		icon: PackageCheckIcon,
		description: "A catalog update is ready to review.",
	},
	draft: {
		label: "Version waiting",
		badgeVariant: "warning",
		icon: ListChecksIcon,
		description: "A saved version is ready to compare.",
	},
	undecided: {
		label: "Not sending yet",
		badgeVariant: "warning",
		icon: ClockIcon,
		description: "A workspace admin can decide when to send.",
	},
} satisfies Record<string, StatusDef>;

function nextDecision(practice: Practice, hasUpdate: boolean, hasProposal: boolean) {
	if (practice.state === "STOPPED") {
		return DECISIONS.stopped;
	}
	if (hasUpdate) {
		return DECISIONS.update;
	}
	if (hasProposal) {
		return DECISIONS.draft;
	}
	if (!practice.sendingDecided) {
		return DECISIONS.undecided;
	}
	return null;
}

type Reads = ReturnType<typeof usePracticeListReads>;

function matchesPractice(
	practice: { kind: string; name: string; description?: string | null },
	filter: { query: string; kind: string | undefined; decision: boolean },
	needsDecision: boolean,
) {
	return (
		(filter.kind === undefined || practice.kind === filter.kind) &&
		(!filter.decision || needsDecision) &&
		(practice.name.toLowerCase().includes(filter.query) ||
			(practice.description ?? "").toLowerCase().includes(filter.query))
	);
}

function addEditableGroups(
	entries: Map<string, PracticeListGroup>,
	groups: readonly PracticeGroup[],
	actions: ((group: PracticeGroup) => React.ReactElement) | undefined,
) {
	if (actions === undefined) {
		return;
	}
	for (const group of groups) {
		entries.set(group.slug, {
			group,
			rows: [],
			hidden: !group.shownToPeople,
			actions: actions(group),
		});
	}
}

function addGroupsWithStandings(
	entries: Map<string, PracticeListGroup>,
	standings: Iterable<WorkspaceGroupSplit>,
) {
	for (const { groupSlug, groupName, groupIcon, groupColor } of standings) {
		if (!entries.has(groupSlug)) {
			entries.set(groupSlug, {
				group: { slug: groupSlug, name: groupName, icon: groupIcon, color: groupColor },
				rows: [],
			});
		}
	}
}

function practiceWords(practice: Practice | MemberPractice) {
	if ("currentVersion" in practice) {
		return {
			name: practice.currentVersion.name ?? practice.slug,
			description: practice.currentVersion.definition?.guidance.whatGoodLooksLike,
		};
	}
	return { name: practice.name, description: practice.description };
}
function practiceGroups(
	data: (Practice | MemberPractice)[],
	reads: Reads,
	filter: { query: string; kind: string | undefined; decision: boolean; active: boolean },
	options: {
		groups: readonly PracticeGroup[];
		workspaceSlug: string;
		href: string;
		rowOutcomes: (practice: Practice | undefined) => PracticeResults | undefined;
		selection: (
			practice: Practice,
		) => NonNullable<PracticeListGroup["rows"][number]["selection"]> | undefined;
		actions?: (group: PracticeGroup) => React.ReactElement;
	},
) {
	const entries = new Map<string, PracticeListGroup>();
	const groupBySlug = new Map(options.groups.map((group) => [group.slug, group]));
	const standings = new Map(
		(reads.standings.isError ? [] : (reads.standings.data?.groups ?? [])).map((group) => [
			group.groupSlug,
			group,
		]),
	);
	const proposals = new Map<string, PracticeProposal[]>();
	for (const proposal of reads.proposals.isError ? [] : (reads.proposals.data ?? [])) {
		const waiting = proposals.get(proposal.slug) ?? [];
		waiting.push(proposal);
		proposals.set(proposal.slug, waiting);
	}
	const pending = new Set(
		(reads.releases.isError ? [] : (reads.releases.data ?? [])).map(
			({ practiceSlug }) => practiceSlug,
		),
	);
	if (!filter.active) {
		addEditableGroups(entries, options.groups, options.actions);
	}
	for (const practice of data) {
		const managed = "currentVersion" in practice ? practice : undefined;
		const { name, description } = practiceWords(practice);
		const waiting = proposals.get(practice.slug) ?? [];
		const proposal = waiting[0];
		const hasUpdate = pending.has(practice.slug);
		const state = managed ? nextDecision(managed, hasUpdate, proposal !== undefined) : null;
		if (!matchesPractice({ kind: practice.kind, name, description }, filter, state !== null)) {
			continue;
		}
		const group =
			"group" in practice ? practice.group : (groupBySlug.get(practice.groupSlug ?? "") ?? null);
		const slug = group?.slug ?? "";
		const splits = standings.get(slug);
		const adminGroup = groupBySlug.get(slug);
		const entry: PracticeListGroup = entries.get(slug) ?? {
			group,
			rows: [],
			hidden: adminGroup?.shownToPeople === false,
			actions: adminGroup && options.actions?.(adminGroup),
		};
		const standing = splits?.practices.find(({ practiceSlug }) => practiceSlug === practice.slug);
		entry.rows.push({
			id: practice.id,
			kind: practice.kind,
			name,
			description,
			link: (
				<InlineLink
					render={
						<Link
							to="/w/$workspaceSlug/practices/$practiceId/{-$practiceTab}"
							params={{ workspaceSlug: options.workspaceSlug, practiceId: practice.id }}
							search={{ returnTo: options.href }}
						/>
					}
				>
					{name}
				</InlineLink>
			),
			split: standing?.split,
			yourStanding: standing?.yourStanding ?? undefined,
			...(options.actions ? managementOf(managed, proposal) : {}),
			outcomes: options.rowOutcomes(managed),
			state:
				state === null || state === DECISIONS.update || state === DECISIONS.draft ? undefined : (
					<StatusBadge def={state} />
				),
			actions:
				hasUpdate || proposal ? (
					<ProposalLinks
						practiceId={practice.id}
						waiting={waiting}
						hasUpdate={hasUpdate}
						workspaceSlug={options.workspaceSlug}
						href={options.href}
					/>
				) : undefined,
			selection: managed ? options.selection(managed) : undefined,
		});
		entries.set(slug, entry);
	}
	if (!filter.active) {
		addGroupsWithStandings(entries, standings.values());
	}
	const grouped = Array.from(entries.entries(), ([slug, group]) =>
		withGroupStanding(group, standings.get(slug)),
	);
	const position = (entry: PracticeListGroup) =>
		groupBySlug.get(entry.group?.slug ?? "")?.position ?? (entry.group === null ? Infinity : 0);
	return grouped.sort((a, b) => position(a) - position(b));
}

function withGroupStanding(group: PracticeListGroup, standing: WorkspaceGroupSplit | undefined) {
	return {
		...group,
		split: standing?.split,
		yourStanding: standing?.yourStanding ?? undefined,
		yourBasis: standing?.yourBasis ?? undefined,
	};
}

function managementOf(practice: Practice | undefined, proposal: PracticeProposal | undefined) {
	if (practice === undefined) {
		return {};
	}
	const reviewer = practice.currentVersion.definition?.reviewedBy;
	const why = reviewer?.humanReason?.description;
	const mode = practice.feedbackMode;
	const sending = practice.sendingDecided
		? FEEDBACK_MODE_LABELS[mode.effective]
		: "Not sending yet";
	return {
		sending: (
			<>
				<span className="block">{sending}</span>
				{practice.sendingDecided && mode.override === null && <span>Workspace default</span>}
			</>
		),
		version:
			practice.state === "DRAFT" ? "Draft" : `Version ${practice.currentVersion.number} · In use`,
		metadata: (
			<div className="flex flex-wrap items-center gap-x-2 gap-y-1 text-xs text-muted-foreground">
				{reviewer && <span>Reviewed by {REVIEWED_BY_LABELS[reviewer.by]}</span>}
				{hasText(why) && <span>{why}</span>}
				{practice.catalogOrigin.state !== "UPDATE_WAITING" && (
					<WorkspaceCatalogOriginBadge origin={practice.catalogOrigin} kind="practice" />
				)}
				{proposal && (
					<StatusBadge def={definitionFor(PRACTICE_TRIAL_STATE_DEFS, proposal.trialState)} />
				)}
			</div>
		),
	};
}

const ranges = { DAYS_7: "7d", DAYS_30: "30d", DAYS_90: "90d", ALL_TIME: "all" } as const;
function useRowOutcomes(
	workspaceSlug: string,
	window: PracticesSearch["window"],
	enabled: boolean,
) {
	const range = ranges[window];
	const { current, activity } = usePracticeActivity(workspaceSlug, range, enabled);
	const label = REVIEW_RANGE_DEFS[range].shortLabel;
	const weeks = new Map(activity.data?.practices.map((row) => [row.practiceId, row.weeks]));
	const failed = current.isError ? current : activity;
	return {
		label: enabled ? label : undefined,
		row: (practice: Practice | undefined) =>
			enabled && practice?.state === "ACTIVE" && !current.isError && current.data
				? {
						workspaceSlug,
						practiceSlug: practice.slug,
						period: practiceReviewPeriod(current.data, practice.slug),
						weeks: activity.isError ? undefined : weeks.get(practice.id),
						label,
					}
				: undefined,
		error: enabled && failed.isError && (
			<QueryErrorAlert
				title="We could not load recent review outcomes"
				error={failed.error}
				pending={failed.isFetching}
				onRetry={() => {
					void failed.refetch();
				}}
			/>
		),
	};
}

function listFilters(query: string, kind: string | undefined, decision: boolean | undefined) {
	const text = query.trim().toLowerCase();
	return {
		query: text,
		kind,
		decision: decision === true,
		active: text.length > 0 || kind !== undefined || decision === true,
	};
}

export function WorkspacePractices() {
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();
	const canReadOwn = Route.useRouteContext({
		select: (context) => context.workspace !== undefined,
	});
	return (
		<PracticeCollection workspaceSlug={workspaceSlug} search={search} canReadOwn={canReadOwn} />
	);
}

function filterGroups(groups: PracticeListGroup[], slug: string | undefined) {
	return slug === undefined ? groups : groups.filter((group) => group.group?.slug === slug);
}

export function PracticeCollection({
	workspaceSlug,
	search,
	canReadOwn,
	editing = false,
}: {
	workspaceSlug: string;
	search: PracticesSearch;
	canReadOwn: boolean;
	editing?: boolean;
}) {
	const { practiceQuery, practiceKind, practiceDecision } = search;
	const navigate = useNavigate();
	const updateFilters = (patch: Partial<PracticesSearch>) => {
		void navigate({
			to: editing ? "/w/$workspaceSlug/practices/manage" : "/w/$workspaceSlug/practices",
			params: { workspaceSlug },
			search: { ...search, ...patch },
			resetScroll: false,
			replace: true,
		});
	};
	const { isAdmin } = useWorkspaceAccess();
	const reads = usePracticeListReads(workspaceSlug, isAdmin, canReadOwn);
	const [ordering, setOrdering] = useState(false);
	const [selected, setSelected] = useState<ReadonlySet<string>>(() => new Set());
	const refresh = useRefreshPractices(workspaceSlug);
	const passkey = reads.admin.isError && isProblemType(reads.admin.error, "passkey-required");
	const useAdminRows = isAdmin && !passkey;
	const outcomes = useRowOutcomes(
		workspaceSlug,
		search.window,
		useAdminRows && canReadOwn && !editing,
	);
	const change = useMutation({
		mutationFn: async ({
			practices,
			operation,
		}: {
			practices: Practice[];
			operation: "stop" | "resume";
		}) => {
			await Promise.all(
				practices.map(async (practice) => {
					const options = {
						path: { workspaceSlug, practiceSlug: practice.slug },
						...inlinePasskey,
						throwOnError: true as const,
					};
					return setPracticeState({
						...options,
						body: { state: operation === "stop" ? "STOPPED" : "ACTIVE" },
					});
				}),
			);
		},
		onSettled: async () => refresh(),
		onError: () => toast.error("We could not save every change"),
	});
	const listState = combinePanelStates(
		useAdminRows
			? [queryLoadState(reads.admin), queryLoadState(reads.groups)]
			: [queryLoadState(reads.members)],
	);
	const href = useLocation({ select: (location) => location.href });
	const adminGroups = reads.groups.isError ? [] : (reads.groups.data ?? []);
	const sending = usePracticeSendingBatch(workspaceSlug);
	const groupControls = usePracticeListGroups(workspaceSlug, adminGroups, reads.admin.data ?? []);
	const reviewers = useBulkReviewerChange(workspaceSlug);
	const [people, setPeople] = useState(false);
	const [reason, setReason] = useState("");
	const data = (useAdminRows ? reads.admin.data : reads.members.data) ?? [];
	const kinds = workKinds(data, practiceKind);
	const choose = (ids: Iterable<string>, checked: boolean) =>
		setSelected((previous) => {
			const next = new Set(previous);
			for (const id of ids) {
				if (checked) {
					next.add(id);
				} else {
					next.delete(id);
				}
			}
			return next;
		});
	const filter = listFilters(practiceQuery, practiceKind, practiceDecision);
	const groups = practiceGroups(data, reads, filter, {
		workspaceSlug,
		href,
		groups: adminGroups,
		actions: editing ? groupControls.actions : undefined,
		rowOutcomes: outcomes.row,
		selection: ({ id }) =>
			editing
				? { checked: selected.has(id), onChange: (checked) => choose([id], checked) }
				: undefined,
	});
	const groupRows = filterGroups(groups, search.practiceGroup);
	const visibleIds = new Set(groupRows.flatMap(({ rows }) => rows.map(({ id }) => id)));
	const chosen = (reads.admin.data ?? []).filter(
		({ id }) => visibleIds.has(id) && selected.has(id),
	);
	const inUse = chosen.filter((practice) => practice.state !== "DRAFT");
	const setReviewer = async (value: "HEPHAESTUS" | "PEOPLE" | "NOBODY" | null) => {
		if (value === "PEOPLE") {
			setReason("");
			setPeople(true);
		} else if (value !== null) {
			await reviewers.setManyReviewers(inUse, { by: value });
			await refresh();
		}
	};
	const reset = () =>
		updateFilters({
			practiceQuery: "",
			practiceGroup: undefined,
			practiceKind: undefined,
			practiceDecision: undefined,
		});
	const reading = (
		<Link
			to="/w/$workspaceSlug/practices"
			params={{ workspaceSlug }}
			search={{ ...search, view: "workspace" }}
		/>
	);

	return (
		<>
			{passkey && (
				<InlineAdminPasskey
					onVerified={() => {
						void reads.admin.refetch();
					}}
				/>
			)}
			<WorkspacePracticeList
				state={listState.status === "ready" ? { status: "ready", groups: groupRows } : listState}
				search={practiceQuery}
				onSearch={(text) => updateFilters({ practiceQuery: text })}
				backTo={editing ? reading : undefined}
				resultsLabel={outcomes.label}
				hasFilters={filter.active || search.practiceGroup !== undefined}
				onReset={reset}
				filters={
					<>
						<GroupFilter
							groups={groups}
							value={search.practiceGroup}
							onChange={(practiceGroup) => updateFilters({ practiceGroup })}
						/>
						{(kinds.length > 1 || practiceKind !== undefined) && (
							<Select
								items={[{ value: "", label: "All work" }, ...kinds]}
								value={practiceKind ?? ""}
								onValueChange={(value) =>
									updateFilters({ practiceKind: hasText(value) ? value : undefined })
								}
							>
								<SelectTrigger aria-label="Work type">
									<SelectValue />
								</SelectTrigger>
								<SelectContent aria-label="Work types" />
							</Select>
						)}
						{useAdminRows && (
							<Toggle
								variant="outline"
								pressed={practiceDecision === true}
								onPressedChange={(pressed) =>
									updateFilters({ practiceDecision: pressed || undefined })
								}
							>
								To decide
							</Toggle>
						)}
					</>
				}
				actions={
					useAdminRows ? (
						<PracticeActions editing={editing} workspaceSlug={workspaceSlug} search={search} />
					) : undefined
				}
				editing={
					editing && useAdminRows ? (
						<EditList
							visibleCount={visibleIds.size}
							chosenCount={chosen.length}
							onChooseVisible={(checked) => choose(visibleIds, checked)}
						>
							<PracticeMoveControl
								groups={adminGroups}
								disabled={chosen.length === 0 || groupControls.moving}
								onMove={async (group) => {
									const members = reads.admin.data ?? [];
									const last = members.filter(({ groupSlug }) => groupSlug === group).length;
									await groupControls.move(
										chosen.filter(({ groupSlug }) => groupSlug !== group),
										group,
										last,
									);
								}}
							/>
							<Select
								items={(["HEPHAESTUS", "PEOPLE", "NOBODY"] as const).map((value) => ({
									value,
									label: REVIEWED_BY_LABELS[value],
								}))}
								value={null}
								disabled={inUse.length === 0 || reviewers.bulk !== null}
								onValueChange={(value, details) => {
									details.cancel();
									void setReviewer(value);
								}}
							>
								<SelectTrigger aria-label="Who reviews" size="sm">
									<SelectValue placeholder="Who reviews" />
								</SelectTrigger>
								<SelectContent aria-label="Reviewers" />
							</Select>
							<Button size="sm" variant="ghost" onClick={groupControls.newGroup}>
								Add group
							</Button>
							<Toggle variant="outline" size="sm" pressed={ordering} onPressedChange={setOrdering}>
								Order practices
							</Toggle>
							<Button
								variant="ghost"
								size="sm"
								disabled={inUse.length === 0 || sending.pending}
								onClick={() => sending.open(inUse)}
							>
								Change sending for all {inUse.length}{" "}
								{inUse.length === 1 ? "practice" : "practices"}
							</Button>
							<Button
								variant="ghost"
								size="sm"
								disabled={
									chosen.every((practice) => practice.state !== "ACTIVE") || change.isPending
								}
								onClick={() =>
									change.mutate({
										practices: chosen.filter((practice) => practice.state === "ACTIVE"),
										operation: "stop",
									})
								}
							>
								Stop
							</Button>
							<Button
								variant="ghost"
								size="sm"
								disabled={
									chosen.every((practice) => practice.state !== "STOPPED") || change.isPending
								}
								onClick={() =>
									change.mutate({
										practices: chosen.filter((practice) => practice.state === "STOPPED"),
										operation: "resume",
									})
								}
							>
								Resume
							</Button>
						</EditList>
					) : undefined
				}
				comparison={
					<>
						{sending.undo}
						{editing && !filter.active && (
							<ExceptionStrip
								groups={[
									{
										label: "To decide",
										count: groupRows
											.flatMap((group) => group.rows)
											.filter((row) => row.state !== undefined || row.actions !== undefined).length,
										render: (
											<Link
												to="/w/$workspaceSlug/practices/manage"
												params={{ workspaceSlug }}
												search={{ ...search, practiceDecision: true }}
											/>
										),
									},
								]}
							/>
						)}
						{outcomes.error}
						{canReadOwn && !editing && <WorkspacePracticeComparison />}
					</>
				}
				standingError={
					reads.standings.isError && (
						<QueryErrorAlert
							title="We could not load workspace standings"
							error={reads.standings.error}
							pending={reads.standings.isFetching}
							onRetry={() => {
								void reads.standings.refetch();
							}}
						/>
					)
				}
				groupDetails={({ slug, name }) => {
					const current = (reads.admin.data ?? []).filter(
						(row) => row.groupSlug === slug && row.state !== "DRAFT",
					);
					return (
						<div className="flex flex-wrap items-center gap-2">
							{canReadOwn &&
								!editing &&
								reads.standings.data?.groups.some((group) => group.groupSlug === slug) === true && (
									<InlineLink
										aria-label={`Details for ${name}`}
										render={
											<Link
												to="."
												resetScroll={false}
												search={(previous) => ({
													...previous,
													detail: [detailStackKey({ kind: "practice-group", id: slug })],
												})}
											/>
										}
									>
										Details
									</InlineLink>
								)}
							{editing && useAdminRows && current.length > 0 && (
								<DropdownMenu>
									<DropdownMenuTrigger
										render={
											<Button
												variant="ghost"
												size="icon-sm"
												aria-label={`Group actions for ${name}`}
												disabled={sending.pending}
											/>
										}
									>
										<EllipsisIcon aria-hidden />
									</DropdownMenuTrigger>
									<DropdownMenuContent>
										<DropdownMenuItem onSelect={() => sending.open(current)}>
											Change sending for all {current.length}{" "}
											{current.length === 1 ? "practice" : "practices"}
										</DropdownMenuItem>
									</DropdownMenuContent>
								</DropdownMenu>
							)}
						</div>
					);
				}}
			/>

			{sending.dialog}
			{editing && ordering && groupControls.order}
			{editing && groupControls.dialogs}
			<ConfirmDialog
				subject={people ? inUse : null}
				title={() => "Change who reviews?"}
				description="New reviews use this reviewer after you save the change."
				details={() => (
					<Textarea
						aria-label="Reason people review"
						value={reason}
						onChange={(event) => setReason(event.currentTarget.value)}
						maxLength={1000}
					/>
				)}
				detailsPending={reason.trim() === ""}
				confirmLabel="Change reviewer"
				confirmVariant="default"
				onConfirm={(practices) => {
					void reviewers.setManyReviewers(practices, { by: "PEOPLE", reason }).then(refresh);
				}}
				onClose={() => setPeople(false)}
			/>
		</>
	);
}

function PracticeActions({
	editing,
	workspaceSlug,
	search,
}: {
	editing: boolean;
	workspaceSlug: string;
	search: PracticesSearch;
}) {
	return editing ? (
		<Button render={<Link to="/w/$workspaceSlug/practices/new" params={{ workspaceSlug }} />}>
			<PlusIcon aria-hidden /> Add practice
		</Button>
	) : (
		<>
			<Button
				variant="ghost"
				size="sm"
				render={
					<Link
						to="/w/$workspaceSlug/practices/results"
						params={{ workspaceSlug }}
						search={{ range: ranges[search.window] }}
					/>
				}
			>
				Results by practice
			</Button>
			<Button
				variant="ghost"
				size="sm"
				render={
					<Link
						to="/w/$workspaceSlug/practices/calibration"
						params={{ workspaceSlug }}
						search={{ range: ranges[search.window] }}
					/>
				}
			>
				Calibration
			</Button>
			<ManageButton
				render={
					<Link
						to="/w/$workspaceSlug/practices/manage"
						params={{ workspaceSlug }}
						search={search}
					/>
				}
			/>
		</>
	);
}

function workKinds(data: readonly { kind: string }[], practiceKind: string | undefined) {
	const kinds = Array.from(new Set(data.map(({ kind }) => kind)), (value) => ({
		value,
		label: itemKindLabel(value),
	}));
	if (practiceKind !== undefined && !kinds.some(({ value }) => value === practiceKind)) {
		kinds.push({ value: practiceKind, label: itemKindLabel(practiceKind) });
	}
	return kinds;
}

function ProposalLinks({
	practiceId,
	waiting,
	hasUpdate,
	workspaceSlug,
	href,
}: {
	practiceId: string;
	waiting: PracticeProposal[];
	hasUpdate: boolean;
	workspaceSlug: string;
	href: string;
}) {
	const params = { workspaceSlug, practiceId, practiceTab: "versions" } as const;
	return (
		<>
			{waiting.map((proposal) => (
				<InlineLink
					key={proposal.versionId}
					render={
						<Link
							to="/w/$workspaceSlug/practices/$practiceId/{-$practiceTab}"
							params={params}
							search={{ returnTo: href, version: proposal.versionId }}
						/>
					}
				>
					Compare version {proposal.versionNumber}
				</InlineLink>
			))}
			{hasUpdate && (
				<InlineLink
					render={
						<Link
							to="/w/$workspaceSlug/practices/$practiceId/{-$practiceTab}"
							params={params}
							search={{ returnTo: href }}
						/>
					}
				>
					Review update
				</InlineLink>
			)}
		</>
	);
}

function GroupFilter({
	groups,
	value,
	onChange,
}: {
	groups: PracticeListGroup[];
	value?: string;
	onChange: (value: string | undefined) => void;
}) {
	const options = groups.flatMap(({ group }) =>
		group ? [{ value: group.slug, label: group.name }] : [],
	);
	if (value === undefined && options.length < 2) {
		return null;
	}
	if (value !== undefined && !options.some((option) => option.value === value)) {
		options.push({ value, label: value });
	}
	return (
		<Select
			items={[{ value: "", label: "All groups" }, ...options]}
			value={value ?? ""}
			onValueChange={(next) => onChange(hasText(next) ? next : undefined)}
		>
			<SelectTrigger aria-label="Practice group">
				<SelectValue />
			</SelectTrigger>
			<SelectContent aria-label="Practice groups" />
		</Select>
	);
}
