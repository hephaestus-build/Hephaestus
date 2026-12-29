import { useMutation, useQueryClient } from "@tanstack/react-query";
import { toast } from "@/lib/toast";

import {
	createCatalogGroupMutation,
	getInstanceCatalogQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { CatalogFormLevel } from "@/areas/practices/admin/catalog/CatalogFormLevel";
import { CatalogGroupForm } from "@/areas/practices/admin/catalog/CatalogGroupForm";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { LevelCancel } from "@/components/patterns/details/drawer/LevelCancel";
import { problemDetailOf } from "@/lib/problem-detail";

export interface CatalogGroupCreateLevelProps {
	nested?: boolean;
	path: LevelPath;
	onDone: () => void;
}

export function CatalogGroupCreateLevel({ nested, path, onDone }: CatalogGroupCreateLevelProps) {
	const queryClient = useQueryClient();
	const createGroup = useMutation({
		...createCatalogGroupMutation(),
		onSuccess: () => {
			void queryClient.invalidateQueries({ queryKey: getInstanceCatalogQueryKey() });
			toast.success("Group created");
			onDone();
		},
		onError: (error) =>
			toast.error("We could not create the group", { description: problemDetailOf(error) }),
	});

	return (
		<CatalogFormLevel kind="group-new" nested={nested} path={path}>
			<CatalogGroupForm
				mode="create"
				cancel={<LevelCancel />}
				pending={createGroup.isPending ? "save" : undefined}
				onSubmit={(group) => createGroup.mutate({ body: { ...group, position: null } })}
			/>
		</CatalogFormLevel>
	);
}
