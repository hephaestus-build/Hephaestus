import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import type { ReactNode } from "react";
import { combineReadFailures } from "@/lib/panel-state";
import { toast } from "@/lib/toast";

import {
	createCatalogPracticeMutation,
	getInstanceCatalogOptions,
	getInstanceCatalogQueryKey,
	getInstanceDefinitionOptionsOptions,
} from "@/api/@tanstack/react-query.gen";
import { CatalogFormLevel } from "@/areas/practices/admin/catalog/CatalogFormLevel";
import { CatalogPracticeForm } from "@/areas/practices/admin/catalog/CatalogPracticeForm";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { LevelCancel } from "@/components/patterns/details/drawer/LevelCancel";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { PracticeDefinitionSkeleton } from "@/components/practice-vocabulary/PracticeDefinitionSkeleton";
import { DrawerBody } from "@/components/ui/drawer";
import { useRetryView } from "@/hooks/use-retry-view";
import { problemIsRetryable, problemDetailOf } from "@/lib/problem-detail";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export interface CatalogPracticeCreateLevelProps {
	nested?: boolean;
	path: LevelPath;
	onDone: () => void;
}

export function CatalogPracticeCreateLevel({
	nested,
	path,
	onDone,
}: CatalogPracticeCreateLevelProps) {
	const queryClient = useQueryClient();
	const catalogOptions = getInstanceCatalogOptions();
	const definitionOptionsOptions = getInstanceDefinitionOptionsOptions();
	const catalogQuery = useQuery(catalogOptions);
	const definitionOptionsQuery = useQuery(definitionOptionsOptions);
	useQueryReadRefusal(catalogOptions.queryKey, catalogQuery.isError, catalogQuery.error);
	useQueryReadRefusal(
		definitionOptionsOptions.queryKey,
		definitionOptionsQuery.isError,
		definitionOptionsQuery.error,
	);
	const readFailure = combineReadFailures(
		[catalogQuery, definitionOptionsQuery],
		(problem) => !problemIsRetryable(problem),
	);
	const refused = readFailure !== undefined && !problemIsRetryable(readFailure.error);
	const { view: editor, failure } = useRetryView(
		undefined,
		!refused && catalogQuery.data !== undefined && definitionOptionsQuery.data !== undefined
			? { groups: catalogQuery.data.groups, definitionOptions: definitionOptionsQuery.data }
			: undefined,
		readFailure,
	);

	const createPractice = useMutation({
		...createCatalogPracticeMutation(),
		onSuccess: () => {
			void queryClient.invalidateQueries({ queryKey: getInstanceCatalogQueryKey() });
			toast.success("Practice created");
			onDone();
		},
		onError: (error) =>
			toast.error("We could not create the practice", { description: problemDetailOf(error) }),
	});

	let body: ReactNode;
	if (editor !== undefined) {
		body = (
			<CatalogPracticeForm
				mode="create"
				cancel={<LevelCancel />}
				groups={editor.groups.map(({ slug, name }) => ({ slug, name }))}
				pending={createPractice.isPending ? "save" : undefined}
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
				onSubmit={({ slug, kind, groupSlug, definition }) =>
					createPractice.mutate({
						body: { slug, kind, groupSlug, definition, workflow: null, position: null },
					})
				}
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
					title="We could not load the practice editor"
					pending={failure.pending}
					onRetry={failure.onRetry}
				/>
			</DrawerBody>
		);
	}

	return (
		<CatalogFormLevel kind="practice-new" nested={nested} path={path}>
			{body}
		</CatalogFormLevel>
	);
}
