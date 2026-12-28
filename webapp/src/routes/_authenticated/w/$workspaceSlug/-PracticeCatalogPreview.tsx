import { useMutation, useQuery } from "@tanstack/react-query";
import { useState } from "react";

import {
	previewGroupAdoptionOptions,
	previewPracticeAdoptionOptions,
} from "@/api/@tanstack/react-query.gen";
import { adoptGroup, adoptPractice } from "@/api/sdk.gen";
import {
	parseGroupAdoptionPreview,
	parsePracticeAdoptionPreview,
} from "@/areas/practices/admin/practices/catalog-adoption";
import { PRACTICE_SETUP_LEVEL_LABELS } from "@/areas/practices/admin/practices/practice-search";
import { WorkspaceGroupAdoptionPanel } from "@/areas/practices/admin/practices/WorkspaceGroupAdoptionPanel";
import { WorkspacePracticeAdoptionPanel } from "@/areas/practices/admin/practices/WorkspacePracticeAdoptionPanel";
import type { DetailStackEntry } from "@/components/patterns/details/drawer/detail-stack";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { Button } from "@/components/ui/button";
import { DrawerBody } from "@/components/ui/drawer";
import { combinePanelStates, panelState, queryLoadState } from "@/lib/panel-state";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { inlinePasskey } from "@/runtime/auth/passkey-challenge";

import { usePracticeEditorReads } from "./-workspace-practices-reads";

export type CatalogLevel = DetailStackEntry<"catalog-group" | "catalog-practice" | "practice">;

interface PreviewProps {
	workspaceSlug: string;
	entry: CatalogLevel;
	path: LevelPath;
	nested: boolean;
	onOpen: (slug: string) => Promise<void>;
	onGroupSaved: () => Promise<void>;
	onPracticePreview: (slug: string) => void;
}

export function PracticeCatalogPreview(props: PreviewProps) {
	switch (props.entry.kind) {
		case "catalog-practice": {
			return <CatalogPracticePreview {...props} />;
		}
		case "catalog-group": {
			return <CatalogGroupPreview {...props} />;
		}
		case "practice": {
			return (
				<>
					<LevelHeader
						nested={props.nested}
						path={props.path}
						current={PRACTICE_SETUP_LEVEL_LABELS.practice}
						title="Already in your workspace"
					/>
					<DrawerBody>
						<Button
							onClick={() => {
								void props.onOpen(props.entry.id);
							}}
						>
							Open practice
						</Button>
					</DrawerBody>
				</>
			);
		}
	}
}

function CatalogPracticePreview({ workspaceSlug, entry, path, nested, onOpen }: PreviewProps) {
	const target = { workspaceSlug, slug: entry.id };
	const { definition } = usePracticeEditorReads(workspaceSlug, true);
	const [changed, setChanged] = useState(false);
	const preview = useQuery({
		...previewPracticeAdoptionOptions({ path: target, ...inlinePasskey }),
		select: parsePracticeAdoptionPreview,
	});
	const mutation = useMutation({
		mutationFn: async (tag: string) => {
			const { data } = await adoptPractice({
				path: target,
				headers: { ...inlinePasskey.headers, "If-Match": tag },
				throwOnError: true,
			});
			await onOpen(data.slug);
		},
		onError: async (error) => {
			if (problemStatusOf(error) === 412) {
				setChanged(true);
				await preview.refetch();
			} else {
				toast.error("We could not add this practice", { description: problemDetailOf(error) });
			}
		},
	});
	const load = combinePanelStates([queryLoadState(preview), queryLoadState(definition)]);
	let state: React.ComponentProps<typeof WorkspacePracticeAdoptionPanel>["state"];
	if (preview.data && definition.data && load.status === "ready") {
		state = {
			status: "ready" as const,
			preview: preview.data,
			definitionOptions: definition.data,
			action: actionOf(changed, mutation.isPending),
		};
	} else {
		state = load.status === "ready" ? { status: "loading" } : load;
	}
	return (
		<WorkspacePracticeAdoptionPanel
			path={path}
			nested={nested}
			state={state}
			onAdopt={() => {
				if (preview.data) {
					mutation.mutate(preview.data.etag);
				}
			}}
		/>
	);
}

function CatalogGroupPreview({
	workspaceSlug,
	entry,
	path,
	nested,
	onGroupSaved,
	onPracticePreview,
}: PreviewProps) {
	const target = { workspaceSlug, slug: entry.id };
	const [changed, setChanged] = useState(false);
	const preview = useQuery({
		...previewGroupAdoptionOptions({ path: target, ...inlinePasskey }),
		select: parseGroupAdoptionPreview,
	});
	const mutation = useMutation({
		mutationFn: async (tag: string) => {
			await adoptGroup({
				path: target,
				headers: { ...inlinePasskey.headers, "If-Match": tag },
				throwOnError: true,
			});
			await onGroupSaved();
		},
		onError: async (error) => {
			if (problemStatusOf(error) === 412) {
				setChanged(true);
				await preview.refetch();
			} else {
				toast.error("We could not add this group", { description: problemDetailOf(error) });
			}
		},
	});
	return (
		<WorkspaceGroupAdoptionPanel
			path={path}
			nested={nested}
			state={panelState(preview, (data) => ({
				status: "ready" as const,
				preview: data,
				action: actionOf(changed, mutation.isPending),
			}))}
			onOpenPractice={onPracticePreview}
			onConfirm={() => {
				if (preview.data) {
					mutation.mutate(preview.data.etag);
				}
			}}
		/>
	);
}

function actionOf(changed: boolean, pending: boolean): "adding" | "stale" | "idle" {
	if (pending) {
		return "adding";
	}
	return changed ? "stale" : "idle";
}
