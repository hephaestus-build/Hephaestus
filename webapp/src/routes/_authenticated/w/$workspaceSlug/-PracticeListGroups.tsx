import { Link } from "@tanstack/react-router";
import { useState } from "react";

import type { Practice, PracticeGroup, UpdatePracticeGroupRequest } from "@/api/types.gen";
import { generateSlug } from "@/areas/practices/admin/practice-editor/constants";
import { SortableCatalogTree } from "@/areas/practices/admin/practice-editor/SortableCatalogTree";
import { WorkspaceCatalogOriginBadge } from "@/areas/practices/admin/practices/WorkspaceCatalogOriginBadge";
import { WorkspaceDeletePracticeGroupDialog } from "@/areas/practices/admin/practices/WorkspaceDeletePracticeGroupDialog";
import { WorkspaceGroupDetailsDialog } from "@/areas/practices/admin/practices/WorkspaceGroupDetailsDialog";
import { WorkspaceResetToCatalogDialog } from "@/areas/practices/admin/practices/WorkspaceResetToCatalogDialog";
import { usePracticeCatalogMutations } from "@/areas/practices/hooks/use-practice-catalog-mutations";
import { usePracticeCatalogReset } from "@/areas/practices/hooks/use-practice-catalog-reset";
import { Section } from "@/components/patterns/page/Section";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { Select, SelectContent, SelectTrigger, SelectValue } from "@/components/ui/select";
import { problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

import { useRefreshPractices } from "./admin/practices/-refresh-practices";

export function usePracticeListGroups(
	workspaceSlug: string,
	groups: PracticeGroup[],
	practices: Practice[],
) {
	const catalog = usePracticeCatalogMutations(workspaceSlug);
	const refresh = useRefreshPractices(workspaceSlug);
	const reset = usePracticeCatalogReset({
		workspaceSlug,
		groups,
		practices,
		mutations: catalog,
		onReset: refresh,
	});
	const [editing, setEditing] = useState<PracticeGroup | null | undefined>();
	const [deleting, setDeleting] = useState<PracticeGroup | null>(null);
	const update = async (group: PracticeGroup, patch: Partial<UpdatePracticeGroupRequest>) => {
		const { slug, name, description, icon, color, shownToPeople } = group;
		await catalog.updateGroup.mutateAsync({
			path: { workspaceSlug, groupSlug: slug },
			body: { name, description, icon, color, shownToPeople, ...patch },
		});
		await refresh();
	};
	const reorder = async (index: number, offset: number) => {
		const slugs = groups.map(({ slug }) => slug);
		const [slug] = slugs.splice(index, 1);
		if (slug === undefined) {
			return;
		}
		slugs.splice(index + offset, 0, slug);
		await catalog.reorderGroups
			.mutateAsync({ path: { workspaceSlug }, body: { slugs } })
			.catch(() => undefined);
		await refresh();
	};
	return {
		newGroup: () => setEditing(null),
		actions: (group: PracticeGroup) => {
			const index = groups.findIndex(({ slug }) => slug === group.slug);
			return (
				<div className="flex flex-wrap gap-1">
					<Button size="sm" variant="ghost" onClick={() => setEditing(group)}>
						Edit group
					</Button>
					<Button
						size="sm"
						variant="ghost"
						onClick={() => {
							void update(group, { shownToPeople: !group.shownToPeople }).catch(() => undefined);
						}}
					>
						{group.shownToPeople ? "Hide group" : "Show group"}
					</Button>
					<Button
						size="sm"
						variant="ghost"
						disabled={index <= 0 || catalog.groupStructurePending}
						onClick={() => {
							void reorder(index, -1);
						}}
					>
						Move up
					</Button>
					<Button
						size="sm"
						variant="ghost"
						disabled={index === groups.length - 1 || catalog.groupStructurePending}
						onClick={() => {
							void reorder(index, 1);
						}}
					>
						Move down
					</Button>
					{group.catalogOrigin.catalogSlug !== null && (
						<Button
							size="sm"
							variant="ghost"
							onClick={() => reset.open({ kind: "group", slug: group.slug })}
						>
							Reset to catalog
						</Button>
					)}
					<Button size="sm" variant="ghost" onClick={() => setDeleting(group)}>
						Delete group
					</Button>
				</div>
			);
		},
		move: async (chosen: readonly Practice[], groupSlug: string | null, start: number) => {
			for (const [index, { slug: practiceSlug }] of chosen.entries()) {
				await catalog.movePractice
					.mutateAsync({
						path: { workspaceSlug, practiceSlug },
						body: { groupSlug, position: start + index },
					})
					.catch(() => undefined);
			}
			await refresh();
		},
		moving: catalog.movePractice.isPending,
		order: (
			<Section title="Order practices">
				<SortableCatalogTree
					groups={groups}
					entries={practices
						.filter(({ state }) => state !== "DRAFT")
						.map((practice) => ({
							...practice,
							name: practice.currentVersion.name ?? practice.slug,
						}))}
					groupReorderDisabled={catalog.groupStructurePending}
					disabledGroupSlugs={catalog.pendingGroupSlugs}
					disabledEntrySlugs={catalog.pendingPracticeSlugs}
					blockedEntryOrderBuckets={catalog.blockedPracticeOrderBuckets}
					blockedMoveDestinationSlugs={catalog.blockedMoveDestinationSlugs}
					showEntryReorderHandles
					onReorderGroups={(slugs) => {
						void catalog.reorderGroups
							.mutateAsync({ path: { workspaceSlug }, body: { slugs } })
							.catch(() => undefined)
							.then(refresh);
					}}
					onPlaceEntry={(practiceSlug, groupSlug, position) => {
						void catalog.movePractice
							.mutateAsync({
								path: { workspaceSlug, practiceSlug },
								body: { groupSlug, position },
							})
							.catch(() => undefined)
							.then(refresh);
					}}
					renderGroupMeta={(group) => (
						<WorkspaceCatalogOriginBadge origin={group.catalogOrigin} kind="group" />
					)}
					renderGroupActions={() => null}
					renderEntryContent={(entry) => (
						<InlineLink
							render={
								<Link
									to="/w/$workspaceSlug/practices/$practiceId/{-$practiceTab}"
									params={{ workspaceSlug, practiceId: entry.id }}
								/>
							}
						>
							{entry.name}
						</InlineLink>
					)}
					renderEntryActions={(entry, actions) => (
						<div className="flex flex-wrap gap-1">
							<Button
								size="sm"
								variant="ghost"
								disabled={!actions.canMoveUp}
								onClick={actions.moveUp}
								aria-label={`Move ${entry.name} up`}
							>
								Up
							</Button>
							<Button
								size="sm"
								variant="ghost"
								disabled={!actions.canMoveDown}
								onClick={actions.moveDown}
								aria-label={`Move ${entry.name} down`}
							>
								Down
							</Button>
						</div>
					)}
					getEmptyLabel={(groupSlug) =>
						groupSlug === null ? "Nothing ungrouped" : "No practices here"
					}
					unassignedLabel="Ungrouped"
				/>
			</Section>
		),
		dialogs: (
			<>
				<WorkspaceGroupDetailsDialog
					group={editing ?? null}
					open={editing !== undefined}
					pending={catalog.createGroup.isPending || catalog.updateGroup.isPending}
					onOpenChange={(open) => {
						if (!open) {
							setEditing(undefined);
						}
					}}
					onSubmit={async ({ name, icon, color }) => {
						try {
							if (editing) {
								await update(editing, { name, icon, color });
							} else {
								await catalog.createGroup.mutateAsync({
									path: { workspaceSlug },
									body: {
										slug: generateSlug(name),
										name,
										icon,
										color,
										description: null,
										position: null,
										shownToPeople: true,
									},
								});
								await refresh();
							}
							return true;
						} catch {
							return false;
						}
					}}
				/>
				<WorkspaceResetToCatalogDialog
					open={reset.target !== null}
					onOpenChange={(open) => {
						if (!open) {
							reset.close();
						}
					}}
					name={reset.name}
					state={reset.state}
					pending={catalog.resetGroup.isPending}
					stale={reset.stale}
					onConfirm={reset.confirm}
				/>
				<WorkspaceDeletePracticeGroupDialog
					group={deleting}
					pending={catalog.deleteGroup.isPending}
					onOpenChange={(open) => {
						if (!open) {
							setDeleting(null);
						}
					}}
					onConfirm={(group) => {
						catalog.deleteGroup.mutate(
							{
								path: { workspaceSlug, groupSlug: group.slug },
								headers: { "If-Match": group.etag },
							},
							{
								onError: (error) => {
									if (problemStatusOf(error) === 412) {
										setDeleting(null);
										toast.error("This group changed. Check it before you delete it.");
										void refresh();
									}
								},
								onSuccess: () => {
									setDeleting(null);
									void refresh();
								},
							},
						);
					}}
					finalFocus={undefined}
				/>
			</>
		),
	};
}

export function PracticeMoveControl({
	groups,
	disabled,
	onMove,
}: {
	groups: readonly PracticeGroup[];
	disabled: boolean;
	onMove: (group: string | null) => Promise<void>;
}) {
	return (
		<Select
			items={[
				{ value: "", label: "Ungrouped" },
				...groups.map(({ slug, name }) => ({ value: slug, label: name })),
			]}
			value={null}
			disabled={disabled}
			onValueChange={(value, details) => {
				details.cancel();
				if (value !== null) {
					void onMove(value === "" ? null : value);
				}
			}}
		>
			<SelectTrigger aria-label="Move to group" size="sm">
				<SelectValue placeholder="Move to group" />
			</SelectTrigger>
			<SelectContent aria-label="Groups to move to" />
		</Select>
	);
}
