import {
	type QueryKey,
	useMutation,
	useQueries,
	useQuery,
	useQueryClient,
} from "@tanstack/react-query";
import { createFileRoute, Link, retainSearchParams } from "@tanstack/react-router";
import { lazy, Suspense, type ReactNode, useId, useRef, useState } from "react";
import { downloadPracticeFiles } from "@/api/sdk.gen";
import { saveBlobFile } from "@/lib/download";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { currentDefinition } from "@/lib/practice-definition";
import { toast } from "@/lib/toast";
import { ImportPractice } from "./-ImportPractice";

import {
	adoptGroupMutation,
	adoptPracticeMutation,
	getPracticeDefinitionOptionsOptions,
	getPracticeOptions,
	listAdoptablePracticesOptions,
	listAdoptablePracticesQueryKey,
	listPracticeGroupsOptions,
	listPracticeProposalsOptions,
	listPracticeGroupsQueryKey,
	listPracticesOptions,
	listPracticesQueryKey,
	listPracticeReleasesOptions,
	previewGroupAdoptionOptions,
	previewPracticeAdoptionOptions,
} from "@/api/@tanstack/react-query.gen";
import type {
	CatalogGroupAdoptionPreview,
	CatalogPracticePreview,
	Practice,
	PracticeGroup,
	UpdatePracticeGroupRequest,
	UpdatePracticeRequest,
} from "@/api/types.gen";
import { generateSlug } from "@/areas/practices/admin/practice-editor/constants";
import {
	type GroupAdoptionPreview,
	parseAdoptablePractices,
	parseGroupAdoptionPreview,
	parsePracticeAdoptionPreview,
	type PracticeAdoptionPreview,
} from "@/areas/practices/admin/practices/catalog-adoption";
import {
	GUARDED_LEVEL_KINDS,
	PRACTICE_SEARCH_PARAMS,
	PRACTICE_SETUP_LEVEL_LABELS,
	practiceSetupSearchSchema,
} from "@/areas/practices/admin/practices/practice-search";
import { PracticeDeletionChangedDialog } from "@/areas/practices/admin/practices/PracticeDeletionChangedDialog";
import { PracticeTreeSkeleton } from "@/areas/practices/admin/practices/PracticeSkeletons";
import { WorkspaceCatalogUpdatesLink } from "@/areas/practices/admin/practices/WorkspaceCatalogUpdatesLink";
import { WorkspaceDeletePracticeDialog } from "@/areas/practices/admin/practices/WorkspaceDeletePracticeDialog";
import { WorkspaceDeletePracticeGroupDialog } from "@/areas/practices/admin/practices/WorkspaceDeletePracticeGroupDialog";
import {
	WorkspaceGroupAdoptionPanel,
	type GroupAdoptionState,
} from "@/areas/practices/admin/practices/WorkspaceGroupAdoptionPanel";
import {
	WorkspacePracticeAdoptionPanel,
	type PracticeAdoptionState,
} from "@/areas/practices/admin/practices/WorkspacePracticeAdoptionPanel";
import {
	type FocusFilter,
	type LibraryState,
	WorkspacePracticeCatalog,
} from "@/areas/practices/admin/practices/WorkspacePracticeCatalog";
import { WorkspacePracticeForm } from "@/areas/practices/admin/practices/WorkspacePracticeForm";
import { WorkspacePracticeFormLevel } from "@/areas/practices/admin/practices/WorkspacePracticeFormLevel";
import type { WorkspacePracticeState } from "@/areas/practices/admin/practices/WorkspacePracticePanel";
import { WorkspaceResetToCatalogDialog } from "@/areas/practices/admin/practices/WorkspaceResetToCatalogDialog";
import { WorkspaceStopPracticeDialog } from "@/areas/practices/admin/practices/WorkspaceStopPracticeDialog";
import { practiceCatalogStructureScope } from "@/areas/practices/hooks/practice-catalog-cache";
import { refreshPracticeGuidance } from "@/areas/practices/hooks/practice-guidance-cache";
import { usePracticeCatalogMutations } from "@/areas/practices/hooks/use-practice-catalog-mutations";
import { usePracticeCatalogReset } from "@/areas/practices/hooks/use-practice-catalog-reset";
import { usePracticeEditor } from "@/areas/practices/hooks/use-practice-editor";
import {
	type DetailStackEntry,
	detailStackKey,
	parseDetailStack,
} from "@/components/patterns/details/drawer/detail-stack";
import {
	type DetailDrawerLevel,
	DetailDrawerStack,
} from "@/components/patterns/details/drawer/DetailDrawerStack";
import { levelPathAt } from "@/components/patterns/details/drawer/level-path";
import { LevelCancel } from "@/components/patterns/details/drawer/LevelCancel";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import {
	PRACTICE_SETUP_LEVEL_KINDS,
	type PracticeSetupLevelKind,
} from "@/components/practice-vocabulary/practice-setup-address";
import { PracticeDefinitionSkeleton } from "@/components/practice-vocabulary/PracticeDefinitionSkeleton";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";
import { DrawerBody } from "@/components/ui/drawer";
import { Skeleton } from "@/components/ui/skeleton";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { isRecord } from "@/lib/is-record";
import { workspaceAdminHead } from "@/lib/page-title";
import { combineReadFailures, panelState } from "@/lib/panel-state";
import { problemIsRetryable, problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { queryOperationId } from "@/lib/query-operation-id";
import { useSearchState } from "@/lib/search-params";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

const HEADING_ID = "practice-setup-heading";

/** The page's heading, in view: a deleted group can be far below it, and UI SDK focuses without a scroll. */
function headingInView() {
	const heading = document.getElementById(HEADING_ID);
	heading?.scrollIntoView({ block: "nearest" });
	return heading;
}

const PracticeProposals = lazy(async () => import("./-PracticeProposals"));
// The workflow and its calibration load with the first opened practice, not with the catalog.
const PracticeWorkflowPanel = lazy(async () => {
	const panel = await import("./-PracticeWorkflowPanel");
	return { default: panel.PracticeWorkflowPanel };
});

type LevelEntry = DetailStackEntry<PracticeSetupLevelKind>;

/** A level's payload, tagged by the kind of entry that produced it; a level not yet created has none. */
type LevelPayload =
	| { kind: "catalog-group"; data: GroupAdoptionPreview }
	| { kind: "catalog-practice"; data: PracticeAdoptionPreview }
	| { kind: "practice"; data: Practice };
type LevelQuery = { data: LevelPayload | null | undefined } | undefined;

/**
 * The read behind one level, keyed by that level's slug. `useQueries` cannot correlate a result with
 * the entry that produced it, so each payload is tagged: without it every read is a union, and a
 * mis-ordered stack is a runtime `undefined.name` rather than a type error.
 */
function levelQueryOptions(workspaceSlug: string, entry: LevelEntry) {
	if (entry.kind === "catalog-group") {
		return {
			...previewGroupAdoptionOptions({ path: { workspaceSlug, slug: entry.id } }),
			select: (data: CatalogGroupAdoptionPreview) =>
				({ kind: "catalog-group", data: parseGroupAdoptionPreview(data) }) as const,
		};
	}
	if (entry.kind === "catalog-practice") {
		return {
			...previewPracticeAdoptionOptions({ path: { workspaceSlug, slug: entry.id } }),
			select: (data: CatalogPracticePreview) =>
				({ kind: "catalog-practice", data: parsePracticeAdoptionPreview(data) }) as const,
		};
	}
	if (entry.kind === "practice-new") {
		// oxlint-disable-next-line hephaestus/no-manual-query-key -- A practice that does not exist yet has nothing on the server to key against; this placeholder only keeps `levelQueries` the same length as the stack.
		return { queryKey: ["practice-new", entry.id], queryFn: () => null, staleTime: Infinity };
	}
	return {
		...getPracticeOptions({ path: { workspaceSlug, practiceSlug: entry.id } }),
		select: (data: Practice) => ({ kind: "practice", data }) as const,
	};
}

/**
 * Reads a level's payload only when it is the kind the caller is rendering. One reader per kind
 * rather than one that takes the kind: a `===` against a value typed by a type parameter narrows
 * nothing, so a shared reader would have to assert back what the tag already proves.
 */
function groupAdoptionAt(query: LevelQuery) {
	const tagged = query?.data;
	return tagged?.kind === "catalog-group" ? tagged.data : undefined;
}
function practiceAdoptionAt(query: LevelQuery) {
	const tagged = query?.data;
	return tagged?.kind === "catalog-practice" ? tagged.data : undefined;
}
function workspacePracticeAt(query: LevelQuery) {
	const tagged = query?.data;
	return tagged?.kind === "practice" ? tagged.data : undefined;
}

function groupDetails(
	group: PracticeGroup,
	patch: Partial<UpdatePracticeGroupRequest>,
): UpdatePracticeGroupRequest {
	const { name, description, icon, color, shownToPeople } = group;
	return { name, description, icon, color, shownToPeople, ...patch };
}

/** What the adoption panel's primary action reads as, once the preview it acts on is known. */
function adoptionAction(stale: boolean, adding: boolean) {
	if (stale) {
		return "stale";
	}
	return adding ? "adding" : "idle";
}

/** A refusal removes the cached view even when another read has a retryable error. */
function readFailure(reads: Parameters<typeof combineReadFailures>[0]) {
	const failure = combineReadFailures(reads, (problem) => !problemIsRetryable(problem));
	return failure === undefined
		? undefined
		: { ...failure, refused: !problemIsRetryable(failure.error) };
}

interface PracticeSetupLevelProps {
	queryKey: QueryKey;
	query: { isError: boolean; error: unknown } | undefined;
	children: ReactNode;
}

/**
 * A drawer level over its own read. Each level the URL opens needs its own component, because the
 * read is one of `useQueries`' results and a hook cannot run inside the stack's render callback.
 */
function PracticeSetupLevel({ queryKey, query, children }: PracticeSetupLevelProps): ReactNode {
	useQueryReadRefusal(queryKey, query?.isError === true, query?.error);
	return children;
}

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/practices/")({
	remountDeps: ({ params }) => params.workspaceSlug,
	head: workspaceAdminHead(PAGE_LABELS["practice-setup"]),
	validateSearch: practiceSetupSearchSchema,
	search: { middlewares: [retainSearchParams(PRACTICE_SEARCH_PARAMS)] },
	component: PracticeCatalogRoute,
});

function PracticeCatalogRoute() {
	const reviewDraftsId = useId();
	const { workspaceSlug } = Route.useParams();
	const { chromeWorkspace } = useWorkspaceAccess();
	const { focus, library, detail } = Route.useSearch();
	const setSearch = useSearchState();

	const [deletingGroup, setDeletingGroup] = useState<PracticeGroup | null>(null);
	const groupDeleted = useRef(false);
	const [deletingPractice, setDeletingPractice] = useState<Practice | null>(null);
	const [stoppingPractice, setStoppingPractice] = useState<Practice | null>(null);
	const downloadPractice = useMutation({
		mutationFn: async (practiceSlug: string) => {
			const { data } = await downloadPracticeFiles({
				path: { workspaceSlug, practiceSlug },
				parseAs: "blob",
				throwOnError: true,
			});
			if (!(data instanceof Blob)) {
				throw new Error("The download did not return a ZIP archive.");
			}
			saveBlobFile(data, `${practiceSlug}.zip`);
		},
		onError: () =>
			toast.error("We could not download the practice. Nothing was changed. Try again."),
	});
	const [staleLevelKey, setStaleLevelKey] = useState<string | null>(null);
	// The practice whose save the server refused with 409, and the version that save was based on.
	const [conflict, setConflict] = useState<{ slug: string; expectedVersionId: string } | null>(
		null,
	);
	const [editorGeneration, setEditorGeneration] = useState(0);
	const catalog = usePracticeCatalogMutations(workspaceSlug);
	const stopPractice = (practice: Practice) => {
		// The dialog shows the last attempt's refusal, which is not about this one.
		catalog.setPracticeState.reset();
		setStoppingPractice(practice);
	};
	const resumePractice = ({ slug: practiceSlug }: Practice) =>
		catalog.setPracticeState.mutate({
			path: { workspaceSlug, practiceSlug },
			body: { state: "ACTIVE" },
		});
	const editor = usePracticeEditor(workspaceSlug);
	const queryClient = useQueryClient();

	// Every open level owns its own preview query, keyed by that level's slug. Sharing one query per
	// kind would let `?detail=practice:a&detail=practice:b` show a's definition while adding b.
	const detailStack = parseDetailStack(detail, PRACTICE_SETUP_LEVEL_KINDS);
	const stackControls = useDetailStack();

	const groupsOptions = listPracticeGroupsOptions({ path: { workspaceSlug } });
	const practicesOptions = listPracticesOptions({ path: { workspaceSlug } });
	const definitionOptionsOptions = getPracticeDefinitionOptionsOptions({ path: { workspaceSlug } });
	const groupsQuery = useQuery(groupsOptions);
	const practicesQuery = useQuery(practicesOptions);
	const proposalOptions = listPracticeProposalsOptions({ path: { workspaceSlug } });
	const proposals = useQuery(proposalOptions);
	useQueryReadRefusal(proposalOptions.queryKey, proposals.isError, proposals.error);
	const releasesQuery = useQuery({
		...listPracticeReleasesOptions({ path: { workspaceSlug } }),
	});
	const definitionOptionsQuery = useQuery(definitionOptionsOptions);
	useQueryReadRefusal(groupsOptions.queryKey, groupsQuery.isError, groupsQuery.error);
	useQueryReadRefusal(practicesOptions.queryKey, practicesQuery.isError, practicesQuery.error);
	useQueryReadRefusal(
		definitionOptionsOptions.queryKey,
		definitionOptionsQuery.isError,
		definitionOptionsQuery.error,
	);
	const catalogQuery = useQuery({
		...listAdoptablePracticesOptions({ path: { workspaceSlug } }),
		select: parseAdoptablePractices,
		enabled: library === true,
	});
	// Tag query payloads because useQueries cannot correlate a union result with its source entry.
	const levelQueries = useQueries({
		queries: detailStack.map((entry) => levelQueryOptions(workspaceSlug, entry)),
	});
	// A refused save belongs to its editor level: closing the level ends it.
	if (
		conflict !== null &&
		!detailStack.some((entry) => entry.kind === "practice-edit" && entry.id === conflict.slug)
	) {
		setConflict(null);
	}

	// A level behind is named by what it shows once that has loaded, and by its kind until then.
	const pathAt = levelPathAt(detailStack, {
		pageLabel: "Practice setup",
		labelOf: (entry, index) => {
			const query = levelQueries[index];
			const label = PRACTICE_SETUP_LEVEL_LABELS[entry.kind];
			if (entry.kind === "catalog-group") {
				return groupAdoptionAt(query)?.definition.name ?? label;
			}
			if (entry.kind === "catalog-practice") {
				return practiceAdoptionAt(query)?.definition.name ?? label;
			}
			if (entry.kind === "practice") {
				const practice = workspacePracticeAt(query);
				return practice === undefined ? label : currentDefinition(practice).name;
			}
			return label;
		},
	});

	const libraryState: LibraryState = panelState(catalogQuery, (practices) => ({
		status: "ready" as const,
		practices,
	}));

	const groups = groupsQuery.data;
	const practices = practicesQuery.data;
	const definitionOptions = definitionOptionsQuery.data;
	/** The groups the editor offers. A hidden group still holds practices but is not a destination. */
	const editableGroups = groupsQuery.data?.filter((group) => group.shownToPeople);

	const catalogReset = usePracticeCatalogReset({
		workspaceSlug,
		groups,
		practices,
		mutations: catalog,
	});

	const invalidateCatalogQueries = async () =>
		Promise.all([
			queryClient.invalidateQueries({
				queryKey: listPracticeGroupsQueryKey({ path: { workspaceSlug } }),
			}),
			queryClient.invalidateQueries({
				queryKey: listPracticesQueryKey({ path: { workspaceSlug } }),
			}),
			queryClient.invalidateQueries({
				queryKey: listAdoptablePracticesQueryKey({ path: { workspaceSlug } }),
			}),
			queryClient.invalidateQueries({
				predicate: ({ queryKey }) => {
					if (queryOperationId(queryKey) !== "previewGroupAdoption") {
						return false;
					}
					const [key] = queryKey;
					return isRecord(key) && isRecord(key.path) && key.path.workspaceSlug === workspaceSlug;
				},
			}),
		]);
	const adoptCatalogGroup = useMutation({
		...adoptGroupMutation(),
		onSuccess: async (result) => {
			stackControls.close(0);
			await Promise.all([
				invalidateCatalogQueries(),
				...result.added.map(async (practice) =>
					refreshPracticeGuidance(queryClient, workspaceSlug, practice.slug),
				),
			]);
			const changes = [
				result.added.length > 0 &&
					`${result.added.length} ${result.added.length === 1 ? "practice" : "practices"} added`,
				result.moved.length > 0 && `${result.moved.length} moved`,
			].filter(Boolean);
			toast.success("Group updated", { description: changes.join(", ") });
		},
		onError: (error) => {
			if (problemStatusOf(error) !== 412) {
				toast.error("We could not add the group. Nothing was changed. Try again.");
			}
		},
	});
	const adoptCatalogPractice = useMutation({
		...adoptPracticeMutation(),
		scope: practiceCatalogStructureScope(workspaceSlug),
	});

	// Closes only the practice level, so the reader lands back in the catalog they were working through.
	const adoptReviewedPractice = async (depth: number) => {
		const entry = detailStack[depth];
		const query = levelQueries[depth];
		const preview = practiceAdoptionAt(query);
		if (!entry || !query || !preview) {
			return;
		}
		setStaleLevelKey(null);
		try {
			const adopted = await adoptCatalogPractice.mutateAsync({
				path: { workspaceSlug, slug: entry.id },
				headers: { "If-Match": preview.etag },
			});
			stackControls.close(depth);
			await Promise.all([
				invalidateCatalogQueries(),
				refreshPracticeGuidance(queryClient, workspaceSlug, adopted.slug),
			]);
			toast.success("Practice added", { description: preview.definition.name });
		} catch (error) {
			if (problemStatusOf(error) !== 412) {
				toast.error("We could not add the practice. Try again.");
				return;
			}
			const refreshed = await query.refetch();
			const current = practiceAdoptionAt(refreshed);
			if (current?.availability === "ADOPTED") {
				await invalidateCatalogQueries();
				toast.info("This practice is already in the workspace");
				stackControls.close(depth);
			} else if (current) {
				setStaleLevelKey(detailStackKey(entry));
			} else {
				toast.error(
					"The catalog changed, and we could not reload the preview. Reopen the practice, then try again.",
				);
			}
		}
	};

	// A refusal hides the tree even over cached data. Any other failure leaves the loaded tree, and a
	// group being named in it, on screen beside the retry.
	const treeFailure = readFailure([groupsQuery, practicesQuery]);
	let catalogTree: ReactNode;
	if (treeFailure?.refused !== true && groups !== undefined && practices !== undefined) {
		const updateGroup = async (groupSlug: string, patch: Partial<UpdatePracticeGroupRequest>) => {
			const group = groups.find(({ slug }) => slug === groupSlug);
			return group
				? catalog.updateGroup.mutateAsync({
						path: { workspaceSlug, groupSlug },
						body: groupDetails(group, patch),
					})
				: Promise.reject(new Error(`No group ${groupSlug}`));
		};
		catalogTree = (
			<>
				{treeFailure !== undefined && (
					<QueryErrorAlert
						error={treeFailure.error}
						title="We could not refresh practices"
						pending={treeFailure.pending}
						onRetry={treeFailure.onRetry}
					/>
				)}
				<WorkspacePracticeCatalog
					itemTypes={definitionOptions?.itemTypes}
					waiting={proposals.isSuccess ? new Set(proposals.data.map((row) => row.slug)) : undefined}
					workspaceSlug={workspaceSlug}
					groups={groups}
					practices={practices}
					pending={{
						groupSlugs: catalog.pendingGroupSlugs,
						practiceSlugs: catalog.pendingPracticeSlugs,
						groupStructure: catalog.groupStructurePending,
						blockedMoveDestinationSlugs: catalog.blockedMoveDestinationSlugs,
						blockedPracticeOrderBuckets: catalog.blockedPracticeOrderBuckets,
						creatingGroup: catalog.createGroup.isPending,
					}}
					focusFilter={focus ?? "ALL"}
					library={{
						open: library === true,
						onOpenChange: (open) => {
							void setSearch((previous) => ({ ...previous, library: open || undefined }));
						},
						state: libraryState,
					}}
					onFocusFilterChange={(next: FocusFilter) => {
						void setSearch((previous) => ({
							...previous,
							focus: next === "ALL" ? undefined : next,
						}));
					}}
					onCreateGroup={async ({ name, icon, color }) => {
						try {
							await catalog.createGroup.mutateAsync({
								path: { workspaceSlug },
								// A null icon or colour means "not chosen": the server seeds the chip from the slug.
								body: {
									slug: generateSlug(name),
									name,
									description: null,
									icon,
									color,
									position: null,
									shownToPeople: true,
								},
							});
							return true;
						} catch {
							return false;
						}
					}}
					onUpdateGroup={async (groupSlug, details) => {
						try {
							await updateGroup(groupSlug, details);
							return true;
						} catch {
							return false;
						}
					}}
					onSetGroupShownToDevelopers={(groupSlug, shownToPeople) => {
						void updateGroup(groupSlug, { shownToPeople }).catch(() => undefined);
					}}
					removedFocusId={HEADING_ID}
					onDeleteGroup={(groupSlug) => {
						groupDeleted.current = false;
						setDeletingGroup(groups.find((group) => group.slug === groupSlug) ?? null);
					}}
					onResetGroup={(groupSlug) => catalogReset.open({ kind: "group", slug: groupSlug })}
					onReorderGroups={(slugs) =>
						catalog.reorderGroups.mutate({ path: { workspaceSlug }, body: { slugs } })
					}
					onSetGroupVisual={(groupSlug, patch) => {
						void updateGroup(groupSlug, patch).catch(() => undefined);
					}}
					onDeletePractice={setDeletingPractice}
					onStopPractice={stopPractice}
					onResumePractice={resumePractice}
					onResetPractice={(practice) =>
						catalogReset.open({ kind: "practice", slug: practice.slug })
					}
					onDownloadPractice={(practice) => {
						if (!downloadPractice.isPending) {
							downloadPractice.mutate(practice.slug);
						}
					}}
					onMovePractice={(practiceSlug, groupSlug, position) =>
						catalog.movePractice.mutate({
							path: { workspaceSlug, practiceSlug },
							body: { groupSlug, position },
						})
					}
				/>
			</>
		);
	} else if (treeFailure === undefined) {
		catalogTree = <PracticeTreeSkeleton groups={3} practicesPerGroup={3} />;
	} else {
		catalogTree = (
			<QueryErrorAlert
				error={treeFailure.error}
				title="We could not load practices"
				pending={treeFailure.pending}
				onRetry={treeFailure.onRetry}
			/>
		);
	}

	/** The editor level: it creates or edits a practice. */
	const renderEditorLevel = (
		entry: LevelEntry,
		level: DetailDrawerLevel,
		query: (typeof levelQueries)[number] | undefined,
	): ReactNode => {
		const creating = entry.kind === "practice-new";
		const editing = creating ? undefined : workspacePracticeAt(query);
		// The form saves and then leaves. It must reject on failure, or the unsaved-changes
		// guard lifts and the draft goes with the level.
		const saved = async (work: Promise<unknown>) => {
			await work;
			stackControls.close(level.depth);
		};
		const refused = !creating && conflict?.slug === entry.id ? conflict : undefined;
		let conflictNotice: ReactNode;
		if (
			refused !== undefined &&
			editing !== undefined &&
			editing.currentVersion.id !== refused.expectedVersionId
		) {
			conflictNotice = (
				<Alert variant="warning" role="alert">
					<AlertTitle>Someone saved a newer version</AlertTitle>
					<AlertDescription>
						<p>
							Nothing was saved. Your changes are still here, so copy what you want to keep. Loading
							version {editing.currentVersion.number} replaces them.
						</p>
						<Button
							size="sm"
							variant="outline"
							className="mt-2"
							onClick={() => {
								setConflict(null);
								setEditorGeneration((generation) => generation + 1);
							}}
						>
							Load version {editing.currentVersion.number}
						</Button>
					</AlertDescription>
				</Alert>
			);
		}
		const update = async (
			practice: Practice,
			request: UpdatePracticeRequest,
			groupSlug?: string | null,
		) => {
			try {
				await editor.update(practice, request, groupSlug);
				setConflict(null);
			} catch (error) {
				if (problemStatusOf(error) === 409) {
					setConflict({ slug: practice.slug, expectedVersionId: request.expectedVersionId });
					void query?.refetch();
				}
				throw error;
			}
		};
		// A refusal hides the form even over cached data. Any other failure leaves a loaded draft
		// open beside the retry.
		const failure = readFailure([groupsQuery, definitionOptionsQuery, query]);
		let body: ReactNode;
		if (
			failure?.refused !== true &&
			editableGroups !== undefined &&
			definitionOptions !== undefined &&
			(creating || editing !== undefined)
		) {
			body = (
				// Split on the loaded practice rather than on `creating`: the guard above has already
				// sent every other way of having none elsewhere, so no practice here means this level is
				// writing a new one.
				<WorkspacePracticeForm
					key={`${entry.id}:${editorGeneration}`}
					{...(editing === undefined
						? {
								mode: "create" as const,
								onSubmit: async (request) => saved(editor.create(request)),
							}
						: {
								mode: "edit" as const,
								initialData: editing,
								notice: conflictNotice,
								onSubmit: async (request, groupSlug) => saved(update(editing, request, groupSlug)),
							})}
					workspaceSlug={workspaceSlug}
					groups={editableGroups}
					definitionOptions={definitionOptions}
					pending={editor.isPending}
					cancel={<LevelCancel />}
				/>
			);
		} else if (failure === undefined) {
			body = (
				<DrawerBody>
					<PracticeDefinitionSkeleton />
				</DrawerBody>
			);
		}
		return (
			<WorkspacePracticeFormLevel nested={level.nested} path={pathAt(level)} creating={creating}>
				{failure !== undefined && (
					<div className="shrink-0 px-6 pb-4">
						<QueryErrorAlert
							{...failure}
							title={
								failure.refused || body === undefined
									? "We could not load the practice editor"
									: "We could not refresh the practice editor"
							}
						/>
					</div>
				)}
				{body}
			</WorkspacePracticeFormLevel>
		);
	};

	const renderLevel = (entry: LevelEntry, level: DetailDrawerLevel): ReactNode => {
		// `levelQueries` is derived from the same stack this callback walks, so index and depth
		// agree. A level read before its query exists is a frame between two states rather than a
		// state of its own, and it reads as loading.
		const query = levelQueries[level.depth];
		const levelPending = query === undefined || query.isPending;
		if (entry.kind === "catalog-group") {
			const groupPreview = groupAdoptionAt(query);
			const adoptGroup = async () => {
				const preview = groupAdoptionAt(query);
				if (!query || !preview) {
					return;
				}
				setStaleLevelKey(null);
				try {
					await adoptCatalogGroup.mutateAsync({
						path: { workspaceSlug, slug: entry.id },
						headers: { "If-Match": preview.etag },
					});
				} catch (error) {
					// Same failure as a practice's, so the same recovery: refresh in place.
					if (problemStatusOf(error) !== 412) {
						return;
					}
					const refreshed = await query.refetch();
					if (refreshed.isSuccess) {
						setStaleLevelKey(detailStackKey(entry));
					} else {
						toast.error(
							"The catalog changed, and we could not reload the group plan. Reopen the group, then try again.",
						);
					}
				}
			};
			const failure = readFailure([query]);
			let state: GroupAdoptionState;
			if (failure !== undefined) {
				state = failure;
			} else if (groupPreview === undefined || levelPending) {
				state = { status: "loading" };
			} else {
				state = {
					status: "ready",
					preview: groupPreview,
					action: adoptionAction(
						staleLevelKey === detailStackKey(entry),
						adoptCatalogGroup.isPending,
					),
				};
			}
			return (
				<WorkspaceGroupAdoptionPanel
					nested={level.nested}
					path={pathAt(level)}
					state={state}
					onOpenPractice={(catalogSlug) =>
						stackControls.open({ kind: "catalog-practice", id: catalogSlug })
					}
					onConfirm={() => {
						void adoptGroup();
					}}
				/>
			);
		}
		if (entry.kind === "practice") {
			const workspacePractice = workspacePracticeAt(query);
			const failure = readFailure([query, definitionOptionsQuery]);
			let state: WorkspacePracticeState;
			if (failure !== undefined) {
				state = failure;
			} else if (
				workspacePractice === undefined ||
				levelPending ||
				definitionOptions === undefined
			) {
				state = { status: "loading" };
			} else {
				state = {
					status: "ready",
					practice: workspacePractice,
					definitionOptions,
					groupName: groups?.find((group) => group.slug === workspacePractice.groupSlug)?.name,
				};
			}
			return (
				<Suspense
					fallback={
						<>
							<LevelHeader
								nested={level.nested}
								path={pathAt(level)}
								current={PRACTICE_SETUP_LEVEL_LABELS.practice}
								loading
							/>
							<DrawerBody>
								<PracticeDefinitionSkeleton />
							</DrawerBody>
						</>
					}
				>
					<PracticeWorkflowPanel
						key={entry.id}
						practiceSlug={entry.id}
						workspaceSlug={workspaceSlug}
						nested={level.nested}
						path={pathAt(level)}
						state={state}
						onResetToCatalog={() => catalogReset.open({ kind: "practice", slug: entry.id })}
						onStop={stopPractice}
						onResume={resumePractice}
						statePending={catalog.pendingPracticeSlugs.has(entry.id)}
					/>
				</Suspense>
			);
		}
		if (entry.kind === "practice-edit" || entry.kind === "practice-new") {
			return renderEditorLevel(entry, level, query);
		}
		const catalogPreview = practiceAdoptionAt(query);
		const failure = readFailure([query, definitionOptionsQuery]);
		let state: PracticeAdoptionState;
		if (failure !== undefined) {
			state = failure;
		} else if (catalogPreview === undefined || levelPending || definitionOptions === undefined) {
			state = { status: "loading" };
		} else {
			state = {
				status: "ready",
				preview: catalogPreview,
				definitionOptions,
				action: adoptionAction(
					staleLevelKey === detailStackKey(entry),
					adoptCatalogPractice.isPending,
				),
			};
		}
		return (
			<WorkspacePracticeAdoptionPanel
				nested={level.nested}
				path={pathAt(level)}
				state={state}
				onAdopt={() => {
					void adoptReviewedPractice(level.depth);
				}}
			/>
		);
	};

	return (
		<PageLayout>
			<PageHeader
				back={
					// Someone who administers the workspace without being a member has no Practices page.
					chromeWorkspace?.practicesEnabled === true && (
						<PageBackLink
							render={<Link to="/w/$workspaceSlug/practices" params={{ workspaceSlug }} />}
						>
							Back to Practices
						</PageBackLink>
					)
				}
				title={PAGE_LABELS["practice-setup"]}
				headingId={HEADING_ID}
				actions={
					<WorkspaceCatalogUpdatesLink
						workspaceSlug={workspaceSlug}
						count={releasesQuery.data?.length}
					/>
				}
				description={
					<>
						Organize this workspace’s practices and add suggestions from the instance catalog.
						Whether each practice is reviewed, and how far its reviews go on their own, is set in{" "}
						<Link
							to="/w/$workspaceSlug/admin/practices/review"
							params={{ workspaceSlug }}
							search={{}}
							className="font-medium underline underline-offset-4 hover:text-foreground"
						>
							Review settings
						</Link>
						.
					</>
				}
			/>
			<Collapsible key={workspaceSlug}>
				<div className="flex flex-wrap gap-2">
					<CollapsibleTrigger id={reviewDraftsId} render={<Button variant="outline" />}>
						Review drafts
					</CollapsibleTrigger>
					<ImportPractice workspaceSlug={workspaceSlug} />
				</div>
				<CollapsibleContent className="mt-3">
					<Suspense fallback={<Skeleton className="h-16 w-full" />}>
						<PracticeProposals
							definitionOptions={definitionOptions}
							deletedFocusId={reviewDraftsId}
							workspaceSlug={workspaceSlug}
						/>
					</Suspense>
				</CollapsibleContent>
			</Collapsible>
			{catalogTree}

			<DetailDrawerStack
				stack={detailStack}
				guardedKinds={GUARDED_LEVEL_KINDS}
				onClose={stackControls.close}
			>
				{(entry, level) => (
					<PracticeSetupLevel
						queryKey={levelQueryOptions(workspaceSlug, entry).queryKey}
						query={levelQueries[level.depth]}
					>
						{renderLevel(entry, level)}
					</PracticeSetupLevel>
				)}
			</DetailDrawerStack>

			{problemStatusOf(catalog.deleteGroup.error) === 412 && (
				<PracticeDeletionChangedDialog subject="group" onClose={catalog.deleteGroup.reset} />
			)}
			<WorkspaceDeletePracticeGroupDialog
				group={deletingGroup}
				finalFocus={() => (groupDeleted.current ? headingInView() : null)}
				pending={catalog.deleteGroup.isPending}
				onOpenChange={(open) => {
					if (!open) {
						setDeletingGroup(null);
					}
				}}
				onConfirm={(group) => {
					catalog.deleteGroup.mutate(
						{ path: { workspaceSlug, groupSlug: group.slug }, headers: { "If-Match": group.etag } },
						{
							onError: (error) => {
								if (problemStatusOf(error) === 412) {
									setDeletingGroup(null);
								}
							},
							onSuccess: () => {
								groupDeleted.current = true;
								setDeletingGroup(null);
							},
						},
					);
				}}
			/>

			{problemStatusOf(catalog.deletePractice.error) === 412 && (
				<PracticeDeletionChangedDialog subject="practice" onClose={catalog.deletePractice.reset} />
			)}
			<WorkspaceDeletePracticeDialog
				practice={deletingPractice}
				pending={catalog.deletePractice.isPending}
				onOpenChange={(open) => {
					if (!open) {
						setDeletingPractice(null);
					}
				}}
				onConfirm={(practice) => {
					catalog.deletePractice.mutate(
						{
							path: { workspaceSlug, practiceSlug: practice.slug },
							headers: { "If-Match": practice.etag },
						},
						{
							onError: (error) => {
								if (problemStatusOf(error) === 412) {
									setDeletingPractice(null);
								}
							},
							onSuccess: () => setDeletingPractice(null),
						},
					);
				}}
			/>

			<WorkspaceStopPracticeDialog
				practice={stoppingPractice}
				pending={catalog.setPracticeState.isPending}
				error={
					catalog.setPracticeState.isError
						? problemDetailOf(catalog.setPracticeState.error)
						: undefined
				}
				onOpenChange={(open) => {
					if (!open) {
						setStoppingPractice(null);
					}
				}}
				onConfirm={(practice) => {
					catalog.setPracticeState.mutate(
						{ path: { workspaceSlug, practiceSlug: practice.slug }, body: { state: "STOPPED" } },
						{ onSuccess: () => setStoppingPractice(null) },
					);
				}}
			/>

			<WorkspaceResetToCatalogDialog
				open={catalogReset.target !== null}
				onOpenChange={(open) => {
					if (!open) {
						catalogReset.close();
					}
				}}
				name={catalogReset.name}
				state={catalogReset.state}
				pending={catalog.resetPractice.isPending || catalog.resetGroup.isPending}
				stale={catalogReset.stale}
				onConfirm={catalogReset.confirm}
			/>
		</PageLayout>
	);
}
