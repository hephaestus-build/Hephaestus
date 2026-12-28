import { useMutation } from "@tanstack/react-query";
import { getRouteApi, Link, useLocation } from "@tanstack/react-router";
import { CirclePauseIcon, ClockIcon, ListChecksIcon, PackageCheckIcon, PlusIcon } from "lucide-react";
import { useState } from "react";

import { setPracticeFeedbackMode, setPracticeState } from "@/api/sdk.gen";
import type { MemberPractice, Practice, PracticeGroup } from "@/api/types.gen";
import {
	type PracticeListGroup,
	WorkspacePracticeList,
} from "@/areas/reviews/practices-across-the-workspace/WorkspacePracticeList";
import { useBulkReviewerChange } from "@/areas/practices/hooks/use-bulk-reviewer-change";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import type { StatusDef } from "@/components/patterns/status/status-def";
import { REVIEWED_BY_LABELS } from "@/components/practice-vocabulary/reviewed-by-defs";
import { Select, SelectContent, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Textarea } from "@/components/ui/textarea";
import { Toggle } from "@/components/ui/toggle";
import { itemKindLabel } from "@/lib/item-kinds";
import { EditList } from "@/components/patterns/results/EditList";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { combinePanelStates, queryLoadState } from "@/lib/panel-state";
import { isProblemType } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { InlineAdminPasskey } from "@/routes/-InlineAdminPasskey";
import { inlinePasskey } from "@/runtime/auth/passkey-challenge";

import { PracticeMoveControl, usePracticeListGroups } from "./-PracticeListGroups";
import { usePracticeListReads } from "./-workspace-practices-reads";
import { useRefreshPractices } from "./admin/practices/-refresh-practices";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/practices");

const DECISIONS = {
	stopped: { label: "Stopped", badgeVariant: "outline", icon: CirclePauseIcon, description: "This practice is stopped." },
	update: { label: "Update", badgeVariant: "secondary", icon: PackageCheckIcon, description: "A catalog update is ready to review." },
	undecided: { label: "Not sending yet", badgeVariant: "warning", icon: ClockIcon, description: "A workspace admin can decide when to send." },
} satisfies Record<string, StatusDef>;

function nextDecision(practice: Practice, hasUpdate: boolean) {
	if (practice.state === "STOPPED") {
		return DECISIONS.stopped;
	}
	if (hasUpdate) {
		return DECISIONS.update;
	}
	if (!practice.sendingDecided) {
		return DECISIONS.undecided;
	}
	return null;
}

type Reads = ReturnType<typeof usePracticeListReads>;

function practiceGroups(
	data: (Practice | MemberPractice)[],
	reads: Reads,
	filter: { query: string; kind: string | undefined; decision: boolean },
	options: {
		groups: readonly PracticeGroup[];
		workspaceSlug: string;
		href: string;
		selection: (practice: Practice) => NonNullable<PracticeListGroup["rows"][number]["selection"]> | undefined;
		actions?: (group: PracticeGroup) => React.ReactElement;
	},
) {
	const entries = new Map<string, PracticeListGroup>();
	const groupBySlug = new Map(options.groups.map((group) => [group.slug, group]));
	const standings = new Map(
		(reads.standings.isError ? [] : reads.standings.data?.groups ?? []).map((group) => [group.groupSlug, group]),
	);
	const pending = new Set(
		(reads.releases.isError ? [] : reads.releases.data ?? []).map(({ practiceSlug }) => practiceSlug),
	);
	if (options.actions && !filter.query && filter.kind === undefined && !filter.decision) {
		for (const group of options.groups) {
			entries.set(group.slug, { group, rows: [], hidden: !group.shownToPeople, actions: options.actions(group) });
		}
	}
	for (const practice of data) {
		const managed = "currentVersion" in practice ? practice : undefined;
		const name = "name" in practice ? practice.name : practice.currentVersion.name ?? practice.slug;
		const description = "description" in practice ? practice.description : managed?.currentVersion.definition?.guidance.whatGoodLooksLike;
		const state = managed ? nextDecision(managed, pending.has(practice.slug)) : null;
		if (
			(filter.kind !== undefined && practice.kind !== filter.kind) ||
			(filter.decision && state === null) ||
			(!name.toLowerCase().includes(filter.query) && !(description ?? "").toLowerCase().includes(filter.query))
		) {
			continue;
		}
		const group = "group" in practice ? practice.group : groupBySlug.get(practice.groupSlug ?? "") ?? null;
		const slug = group?.slug ?? "";
		const splits = standings.get(slug);
		const adminGroup = groupBySlug.get(slug);
		const entry = entries.get(slug) ?? {
			group,
			rows: [],
			hidden: adminGroup?.shownToPeople === false,
			actions: adminGroup && options.actions?.(adminGroup),
		};
		entry.rows.push({
			id: practice.id,
			name,
			description,
			link: (
				<InlineLink render={<Link
					to="/w/$workspaceSlug/practices/$practiceId/{-$practiceTab}"
					params={{ workspaceSlug: options.workspaceSlug, practiceId: practice.id }}
					search={{ returnTo: options.href }}
				/>}>{name}</InlineLink>
			),
			split: splits?.practices.find(({ practiceSlug }) => practiceSlug === practice.slug)?.split,
			state: state === null ? undefined : <StatusBadge def={state} />,
			selection: managed ? options.selection(managed) : undefined,
		});
		entries.set(slug, entry);
	}
	const grouped = Array.from(entries.entries(), ([slug, group]) => {
		const hiddenCell = group.rows.some(({ split }) => (split?.people ?? 0) < 5);
		const split = filter.query || filter.kind !== undefined || filter.decision || hiddenCell ? undefined : standings.get(slug)?.split;
		return { ...group, split };
	});
	return grouped.sort((a, b) => {
		const position = (entry: PracticeListGroup) => groupBySlug.get(entry.group?.slug ?? "")?.position ?? (entry.group === null ? Infinity : 0);
		return position(a) - position(b);
	});
}

export function WorkspacePractices() {
	const { workspaceSlug } = Route.useParams();
	const { practiceQuery, practiceKind, practiceDecision } = Route.useSearch();
	const navigate = Route.useNavigate();
	const { isAdmin } = useWorkspaceAccess();
	const reads = usePracticeListReads(workspaceSlug, isAdmin);
	const [editing, setEditing] = useState(false);
	const [selected, setSelected] = useState<ReadonlySet<string>>(() => new Set());
	const refresh = useRefreshPractices(workspaceSlug);
	const passkey = reads.admin.isError && isProblemType(reads.admin.error, "passkey-required");
	const useAdminRows = isAdmin && !passkey;
	const change = useMutation({
		mutationFn: async ({
			practices,
			operation,
		}: {
			practices: Practice[];
			operation: "off" | "stop" | "resume";
		}) => {
			await Promise.all(
				practices.map((practice) => {
					const options = {
						path: { workspaceSlug, practiceSlug: practice.slug },
						...inlinePasskey,
						throwOnError: true as const,
					};
					return operation === "off"
						? setPracticeFeedbackMode({ ...options, body: { feedbackMode: "OFF" } })
						: setPracticeState({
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
	const adminGroups = reads.groups.isError ? [] : reads.groups.data ?? [];
	const groupControls = usePracticeListGroups(workspaceSlug, adminGroups);
	const reviewers = useBulkReviewerChange(workspaceSlug);
	const [people, setPeople] = useState(false);
	const [reason, setReason] = useState("");
	const data = useAdminRows ? reads.admin.data ?? [] : reads.members.data ?? [];
	const kinds = Array.from(new Set(data.map(({ kind }) => kind)), (value) => ({ value, label: itemKindLabel(value) }));
	const choose = (ids: Iterable<string>, checked: boolean) => setSelected((previous) => {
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
	const groupRows = practiceGroups(data, reads,
		{ query: practiceQuery.trim().toLowerCase(), kind: practiceKind, decision: practiceDecision === true },
		{
			workspaceSlug, href, groups: adminGroups, actions: editing ? groupControls.actions : undefined,
			selection: ({ id }) => editing ? { checked: selected.has(id), onChange: (checked) => choose([id], checked) } : undefined,
		},
	);
	const visibleIds = new Set(groupRows.flatMap(({ rows }) => rows.map(({ id }) => id)));
	const chosen = (useAdminRows ? reads.admin.data ?? [] : []).filter(({ id }) => visibleIds.has(id) && selected.has(id));
	const setReviewer = async (value: "HEPHAESTUS" | "PEOPLE" | "NOBODY" | null) => {
		if (value === "PEOPLE") {
			setReason("");
			setPeople(true);
		} else if (value !== null) {
			await reviewers.setManyReviewers(chosen, { by: value });
			await refresh();
		}
	};
	const reset = () =>
		void navigate({
			search: (previous) => ({
				...previous,
				practiceQuery: "",
				practiceKind: undefined,
				practiceDecision: undefined,
			}),
			replace: true,
		});

	return (
		<>
			{passkey && <InlineAdminPasskey onVerified={() => void reads.admin.refetch()} />}
			<WorkspacePracticeList
				state={listState.status === "ready" ? { status: "ready", groups: groupRows } : listState}
				search={practiceQuery}
				onSearch={(practiceQuery) =>
					void navigate({ search: (previous) => ({ ...previous, practiceQuery }), replace: true })
				}
				hasFilters={
					practiceQuery.length > 0 || practiceKind !== undefined || practiceDecision === true
				}
				onReset={reset}
				filters={
					<>
						<Select
							items={[{ value: "", label: "All work" }, ...kinds]}
							value={practiceKind ?? ""}
							onValueChange={async (value) => {
								await navigate({ search: (previous) => ({ ...previous, practiceKind: value || undefined }), replace: true, resetScroll: false });
							}}
						>
							<SelectTrigger aria-label="Work type"><SelectValue /></SelectTrigger>
							<SelectContent aria-label="Work types" />
						</Select>
						{useAdminRows && (
							<Toggle variant="outline" pressed={practiceDecision === true} onPressedChange={async (pressed) => {
								await navigate({ search: (previous) => ({ ...previous, practiceDecision: pressed || undefined }), replace: true, resetScroll: false });
							}}>
								To decide
							</Toggle>
						)}
					</>
				}
				actions={
					useAdminRows ? (
						<>
							<Button
								variant="outline"
								onClick={() => {
									setEditing(!editing);
									if (editing) setSelected(new Set());
								}}
							>
								<ListChecksIcon aria-hidden />
								{editing ? "Done" : "Edit list"}
							</Button>
							<Button
								render={
									<Link
										to="/w/$workspaceSlug/practices/new"
										params={{ workspaceSlug }}
									/>
								}
							>
								<PlusIcon aria-hidden />
								Add practice
							</Button>
						</>
					) : undefined
				}
				editing={
					editing && useAdminRows ? (
						<EditList
							visibleCount={visibleIds.size}
							chosenCount={chosen.length}
							onChooseVisible={(checked) => choose(visibleIds, checked)}
						>
							<PracticeMoveControl groups={adminGroups} disabled={chosen.length === 0 || groupControls.moving} onMove={async (group) => {
								const members = reads.admin.data ?? [];
								const last = members.filter(({ groupSlug }) => groupSlug === group).length;
								await groupControls.move(chosen.filter(({ groupSlug }) => groupSlug !== group), group, last);
							}} />
							<Select
								items={(["HEPHAESTUS", "PEOPLE", "NOBODY"] as const).map((value) => ({ value, label: REVIEWED_BY_LABELS[value] }))}
								value={null}
								disabled={chosen.length === 0 || reviewers.bulk !== null}
								onValueChange={setReviewer}
							>
								<SelectTrigger aria-label="Who reviews" size="sm"><SelectValue placeholder="Who reviews" /></SelectTrigger>
								<SelectContent aria-label="Reviewers" />
							</Select>
							<Button size="sm" variant="ghost" onClick={groupControls.newGroup}>Add group</Button>
							<Button
								variant="ghost"
								size="sm"
								disabled={chosen.length === 0 || change.isPending}
								onClick={() => change.mutate({ practices: chosen, operation: "off" })}
							>
								Do not send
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
			/>
			{editing && groupControls.dialogs}
			<ConfirmDialog
				subject={people ? chosen : null}
				title={() => "Change who reviews?"}
				description="The reason appears with the proposed reviewer."
				details={() => <Textarea aria-label="Reason people review" value={reason} onChange={(event) => setReason(event.currentTarget.value)} maxLength={1000} />}
				detailsPending={reason.trim() === ""}
				confirmLabel="Save proposed change"
				confirmVariant="default"
				onConfirm={async (practices) => {
					await reviewers.setManyReviewers(practices, { by: "PEOPLE", reason });
					await refresh();
				}}
				onClose={() => setPeople(false)}
			/>
		</>
	);
}
