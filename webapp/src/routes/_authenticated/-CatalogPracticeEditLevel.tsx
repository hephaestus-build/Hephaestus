import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { type ReactNode, useState } from "react";
import { combineReadFailures, readRetry } from "@/components/common/panel-state";
import { toast } from "@/lib/toast";

import {
	acceptCatalogPracticeReleaseMutation,
	acknowledgeCatalogPracticeMutation,
	getCatalogPracticeOptions,
	getCatalogPracticeQueryKey,
	getCatalogPracticeReleaseOptions,
	getInstanceCatalogOptions,
	getInstanceCatalogQueryKey,
	getInstanceDefinitionOptionsOptions,
	resetCatalogPracticeMutation,
	updateCatalogPracticeMutation,
} from "@/api/@tanstack/react-query.gen";
import type { CatalogGroup, CatalogPractice, PracticeDefinitionOptions } from "@/api/types.gen";
import { CatalogFormLevel } from "@/areas/practices/admin/catalog/CatalogFormLevel";
import { CatalogPracticeForm } from "@/areas/practices/admin/catalog/CatalogPracticeForm";
import { UnsavedPracticeDraft } from "@/areas/practices/admin/practice-editor/unsaved-practice-draft";
import { PracticeReleaseReview } from "@/areas/practices/admin/practices/PracticeReleaseReview";
import {
	PracticeDefinitionSkeleton,
	PracticeReleaseSkeleton,
} from "@/areas/practices/admin/practices/PracticeSkeletons";
import { QueryErrorAlert, queryErrorIsRetryable } from "@/components/common/QueryErrorAlert";
import { useRetryView } from "@/components/common/use-retry-view";
import type { LevelPath } from "@/components/layout/detail-drawer/DetailPath";
import { LevelCancel } from "@/components/layout/detail-drawer/LevelCancel";
import { DrawerBody } from "@/components/ui/drawer";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export interface CatalogPracticeEditLevelProps {
	practiceSlug: string;
	nested?: boolean;
	path: LevelPath;
	onDone: () => void;
}

export function CatalogPracticeEditLevel({
	practiceSlug,
	nested,
	path,
	onDone,
}: CatalogPracticeEditLevelProps) {
	const practiceOptions = getCatalogPracticeOptions({ path: { slug: practiceSlug } });
	const catalogOptions = getInstanceCatalogOptions();
	const definitionOptionsOptions = getInstanceDefinitionOptionsOptions();
	const practiceQuery = useQuery(practiceOptions);
	const catalogQuery = useQuery(catalogOptions);
	const definitionOptionsQuery = useQuery(definitionOptionsOptions);
	useQueryReadRefusal(practiceOptions.queryKey, practiceQuery.isError, practiceQuery.error);
	useQueryReadRefusal(catalogOptions.queryKey, catalogQuery.isError, catalogQuery.error);
	useQueryReadRefusal(
		definitionOptionsOptions.queryKey,
		definitionOptionsQuery.isError,
		definitionOptionsQuery.error,
	);
	const readFailure = combineReadFailures(
		[practiceQuery, catalogQuery, definitionOptionsQuery],
		(problem) => !queryErrorIsRetryable(problem),
	);
	const refused = readFailure !== undefined && !queryErrorIsRetryable(readFailure.error);
	const { view: editor, failure } = useRetryView(
		practiceSlug,
		!refused &&
			practiceQuery.data !== undefined &&
			catalogQuery.data !== undefined &&
			definitionOptionsQuery.data !== undefined
			? {
					practice: practiceQuery.data,
					groups: catalogQuery.data.groups,
					definitionOptions: definitionOptionsQuery.data,
				}
			: undefined,
		readFailure,
	);

	let body: ReactNode;
	if (editor !== undefined) {
		body = (
			<LoadedCatalogPracticeEditor
				key={practiceSlug}
				practiceSlug={practiceSlug}
				initialPractice={editor.practice}
				groups={editor.groups}
				definitionOptions={editor.definitionOptions}
				refreshAlert={
					failure === undefined ? undefined : (
						<QueryErrorAlert
							error={failure.error}
							title="We could not refresh the practice editor"
							pending={failure.pending}
							onRetry={failure.onRetry}
						/>
					)
				}
				onDone={onDone}
			/>
		);
	} else if (failure === undefined) {
		body = (
			<DrawerBody>
				<PracticeDefinitionSkeleton />
			</DrawerBody>
		);
	} else {
		body = (
			<DrawerBody>
				<QueryErrorAlert
					error={failure.error}
					title="We could not load the practice"
					pending={failure.pending}
					onRetry={failure.onRetry}
				/>
			</DrawerBody>
		);
	}

	return (
		<CatalogFormLevel kind="practice-edit" nested={nested} path={path}>
			{body}
		</CatalogFormLevel>
	);
}

interface LoadedCatalogPracticeEditorProps {
	practiceSlug: string;
	initialPractice: CatalogPractice;
	groups: CatalogGroup[];
	definitionOptions: PracticeDefinitionOptions;
	refreshAlert: ReactNode;
	onDone: () => void;
}

function LoadedCatalogPracticeEditor({
	practiceSlug,
	initialPractice,
	groups,
	definitionOptions,
	refreshAlert,
	onDone,
}: LoadedCatalogPracticeEditorProps) {
	const queryClient = useQueryClient();
	const [basePractice, setBasePractice] = useState(initialPractice);
	const [conflict, setConflict] = useState(false);
	const [refreshingBase, setRefreshingBase] = useState(false);
	const [formGeneration, setFormGeneration] = useState(0);
	const detailOptions = getCatalogPracticeOptions({ path: { slug: practiceSlug } });
	const detailQueryKey = getCatalogPracticeQueryKey({ path: { slug: practiceSlug } });
	const releaseQuery = useQuery({
		...getCatalogPracticeReleaseOptions({ path: { slug: practiceSlug } }),
		enabled: basePractice.state === "UPDATE_WAITING",
	});
	const acceptRelease = useMutation({
		...acceptCatalogPracticeReleaseMutation(),
		onSuccess: (updated) => {
			queryClient.setQueryData(detailQueryKey, updated);
			void queryClient.invalidateQueries({ queryKey: getInstanceCatalogQueryKey() });
			setBasePractice(updated);
			setFormGeneration((generation) => generation + 1);
			toast.success("Selected practice changes accepted");
		},
		onError: (error) => {
			if (problemStatusOf(error) === 412) {
				setConflict(true);
				void queryClient.invalidateQueries({ queryKey: getInstanceCatalogQueryKey() });
				void releaseQuery.refetch();
			}
			toast.error("We could not accept the update", { description: problemDetailOf(error) });
		},
	});
	const declineRelease = useMutation({
		...acknowledgeCatalogPracticeMutation(),
		onSuccess: (updated) => {
			queryClient.setQueryData(detailQueryKey, updated);
			void queryClient.invalidateQueries({ queryKey: getInstanceCatalogQueryKey() });
			setBasePractice(updated);
			toast.success("Practice update declined");
		},
		onError: (error) => {
			if (problemStatusOf(error) === 412) {
				setConflict(true);
				void queryClient.invalidateQueries({ queryKey: getInstanceCatalogQueryKey() });
				void releaseQuery.refetch();
			}
			toast.error("We could not decline the update", { description: problemDetailOf(error) });
		},
	});
	const updatePractice = useMutation({
		...updateCatalogPracticeMutation(),
		onSuccess: (updated) => {
			queryClient.setQueryData(detailQueryKey, updated);
			void queryClient.invalidateQueries({ queryKey: getInstanceCatalogQueryKey() });
			toast.success("Practice updated");
			onDone();
		},
		onError: (error) => {
			if (problemStatusOf(error) === 412) {
				setConflict(true);
				return;
			}
			toast.error("We could not update the practice", { description: problemDetailOf(error) });
		},
	});
	const resetPractice = useMutation({
		...resetCatalogPracticeMutation(),
		onSuccess: (updated: CatalogPractice) => {
			queryClient.setQueryData(detailQueryKey, updated);
			void queryClient.invalidateQueries({ queryKey: getInstanceCatalogQueryKey() });
			setBasePractice(updated);
			setFormGeneration((generation) => generation + 1);
			setConflict(false);
			toast.success(
				basePractice.state === "UPDATE_WAITING"
					? "Hephaestus update applied"
					: "Hephaestus default restored",
			);
		},
		onError: (error) => {
			if (problemStatusOf(error) === 412) {
				toast.error(
					"The catalog changed before this action was saved. Reopen the practice to see the latest version.",
				);
				void queryClient.invalidateQueries({ queryKey: detailQueryKey });
				void queryClient.invalidateQueries({ queryKey: getInstanceCatalogQueryKey() });
				return;
			}
			toast.error("We could not apply the Hephaestus version", {
				description: problemDetailOf(error),
			});
		},
	});
	const keepCurrentDefinition = useMutation({
		...acknowledgeCatalogPracticeMutation(),
		onSuccess: (updated: CatalogPractice) => {
			queryClient.setQueryData(detailQueryKey, updated);
			void queryClient.invalidateQueries({ queryKey: getInstanceCatalogQueryKey() });
			setBasePractice(updated);
			setConflict(false);
			toast.success(
				basePractice.state === "NO_LONGER_SHIPPED"
					? "Saved practice is now custom"
					: "Saved version kept",
			);
		},
		onError: (error) => {
			if (problemStatusOf(error) === 412) {
				toast.error(
					"The catalog changed before this action was saved. Reopen the practice to see the latest version.",
				);
				void queryClient.invalidateQueries({ queryKey: detailQueryKey });
				void queryClient.invalidateQueries({ queryKey: getInstanceCatalogQueryKey() });
				return;
			}
			toast.error("We could not keep the saved version", { description: problemDetailOf(error) });
		},
	});

	const refreshBase = async (keepDraft: boolean) => {
		setRefreshingBase(true);
		try {
			await queryClient.invalidateQueries({
				queryKey: detailQueryKey,
				exact: true,
				refetchType: "none",
			});
			const latest: CatalogPractice = await queryClient.query({ ...detailOptions, retry: false });
			setBasePractice(latest);
			if (!keepDraft) {
				setFormGeneration((generation) => generation + 1);
			}
			setConflict(false);
		} catch (error) {
			toast.error("We could not load the current version", { description: problemDetailOf(error) });
		}
		setRefreshingBase(false);
	};
	let releaseReview: ReactNode;
	if (releaseQuery.isPending) {
		releaseReview = <PracticeReleaseSkeleton rows={3} />;
	} else if (releaseQuery.isError) {
		releaseReview = (
			<QueryErrorAlert
				error={releaseQuery.error}
				title="We could not load the update"
				{...readRetry(releaseQuery)}
			/>
		);
	} else {
		const release = releaseQuery.data;
		const reloadIfClean = (dirty: boolean) => ({
			onError: (error: unknown) => {
				if (!dirty && problemStatusOf(error) === 412) {
					void refreshBase(false);
				}
			},
		});
		releaseReview = (
			<UnsavedPracticeDraft.Consumer>
				{(dirty) => (
					<PracticeReleaseReview
						disabled={updatePractice.isPending || conflict}
						key={release.etag}
						proposal={release}
						pending={
							(acceptRelease.isPending ? "accept" : null) ??
							(declineRelease.isPending ? "decline" : null)
						}
						declineNote="Declining keeps your practice as it is until the next Hephaestus update. Restore Hephaestus default stays available on the practice."
						onAccept={(choices) =>
							acceptRelease.mutate(
								{
									path: { slug: practiceSlug },
									headers: { "If-Match": `"${release.etag}"` },
									body: { choices },
								},
								reloadIfClean(dirty),
							)
						}
						onDecline={() =>
							declineRelease.mutate(
								{
									path: { slug: practiceSlug },
									headers: { "If-Match": `"${release.etag}"` },
								},
								reloadIfClean(dirty),
							)
						}
					/>
				)}
			</UnsavedPracticeDraft.Consumer>
		);
	}

	return (
		<CatalogPracticeForm
			key={`${practiceSlug}-${formGeneration}`}
			mode="edit"
			cancel={<LevelCancel />}
			practice={basePractice}
			groups={groups.map(({ slug, name }) => ({ slug, name }))}
			definitionOptions={definitionOptions}
			pending={updatePractice.isPending}
			disabled={acceptRelease.isPending || declineRelease.isPending || refreshingBase}
			isResetPending={resetPractice.isPending}
			isKeepPending={keepCurrentDefinition.isPending}
			releaseReview={releaseReview}
			refreshAlert={refreshAlert}
			conflict={conflict && !refreshingBase}
			onContinueWithDraft={(dirty) => {
				void refreshBase(dirty);
			}}
			onUseHephaestusVersion={() => {
				setConflict(false);
				resetPractice.mutate({
					path: { slug: practiceSlug },
					headers: { "If-Match": `"${basePractice.etag}"` },
				});
			}}
			onKeepCurrentDefinition={() => {
				setConflict(false);
				keepCurrentDefinition.mutate({
					path: { slug: practiceSlug },
					headers: { "If-Match": `"${basePractice.etag}"` },
				});
			}}
			onSubmit={({ groupSlug, definition }) => {
				setConflict(false);
				updatePractice.mutate({
					path: { slug: practiceSlug },
					headers: { "If-Match": `"${basePractice.etag}"` },
					body: {
						kind: basePractice.kind,
						groupSlug,
						definition,
						position: null,
					},
				});
			}}
		/>
	);
}
