import { useState } from "react";

import type { Practice, PracticeGroup, UpdatePracticeGroupRequest } from "@/api/types.gen";
import { WorkspaceDeletePracticeGroupDialog } from "@/areas/practices/admin/practices/WorkspaceDeletePracticeGroupDialog";
import { WorkspaceGroupDetailsDialog } from "@/areas/practices/admin/practices/WorkspaceGroupDetailsDialog";
import { usePracticeCatalogMutations } from "@/areas/practices/hooks/use-practice-catalog-mutations";
import { Button } from "@/components/ui/button";
import { Select, SelectContent, SelectTrigger, SelectValue } from "@/components/ui/select";
import { generateSlug } from "@/areas/practices/admin/practice-editor/constants";

import { useRefreshPractices } from "./admin/practices/-refresh-practices";

export function usePracticeListGroups(workspaceSlug: string, groups: readonly PracticeGroup[]) {
	const catalog = usePracticeCatalogMutations(workspaceSlug);
	const refresh = useRefreshPractices(workspaceSlug);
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
		await catalog.reorderGroups.mutateAsync({ path: { workspaceSlug }, body: { slugs } }).catch(() => undefined);
		await refresh();
	};
	return {
		newGroup: () => setEditing(null),
		actions: (group: PracticeGroup) => {
			const index = groups.findIndex(({ slug }) => slug === group.slug);
			return (
				<div className="flex flex-wrap gap-1">
					<Button size="sm" variant="ghost" onClick={() => setEditing(group)}>Edit group</Button>
					<Button size="sm" variant="ghost" onClick={async () => update(group, { shownToPeople: !group.shownToPeople }).catch(() => undefined)}>
						{group.shownToPeople ? "Hide group" : "Show group"}
					</Button>
					<Button size="sm" variant="ghost" disabled={index <= 0 || catalog.groupStructurePending} onClick={async () => reorder(index, -1)}>Move up</Button>
					<Button size="sm" variant="ghost" disabled={index === groups.length - 1 || catalog.groupStructurePending} onClick={async () => reorder(index, 1)}>Move down</Button>
					<Button size="sm" variant="ghost" onClick={() => setDeleting(group)}>Delete group</Button>
				</div>
			);
		},
		move: async (practices: readonly Practice[], groupSlug: string | null, start: number) => {
			for (const [index, { slug: practiceSlug }] of practices.entries()) {
				await catalog.movePractice.mutateAsync({
					path: { workspaceSlug, practiceSlug },
					body: { groupSlug, position: start + index },
				}).catch(() => undefined);
			}
			await refresh();
		},
		moving: catalog.movePractice.isPending,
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
									body: { slug: generateSlug(name), name, icon, color, description: null, position: null, shownToPeople: true },
								});
								await refresh();
							}
							return true;
						} catch {
							return false;
						}
					}}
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
						catalog.deleteGroup.mutate({ path: { workspaceSlug, groupSlug: group.slug }, headers: { "If-Match": group.etag } }, {
							onSuccess: async () => {
								setDeleting(null);
								await refresh();
							},
						});
					}}
					finalFocus={undefined}
				/>
			</>
		),
	};
}

export function PracticeMoveControl({ groups, disabled, onMove }: {
	groups: readonly PracticeGroup[];
	disabled: boolean;
	onMove: (group: string | null) => Promise<void>;
}) {
	return (
		<Select
			items={[{ value: "", label: "Ungrouped" }, ...groups.map(({ slug, name }) => ({ value: slug, label: name }))]}
			value={null}
			disabled={disabled}
			onValueChange={async (value) => {
				if (value !== null) {
					await onMove(value || null);
				}
			}}
		>
			<SelectTrigger aria-label="Move to group" size="sm"><SelectValue placeholder="Move to group" /></SelectTrigger>
			<SelectContent aria-label="Groups to move to" />
		</Select>
	);
}
