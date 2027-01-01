import { useQuery } from "@tanstack/react-query";
import {
	getPracticeGuidanceOptions,
	listReviewedPracticesOptions,
} from "@/api/@tanstack/react-query.gen";
import { PracticeDetail } from "@/areas/learning/material/guidance/PracticeDetail";
import { useWorkspaceAccess } from "@/app/access/use-workspace-access";
import { combineReadFailures } from "@/lib/panel-state";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export function PracticeRead({
	workspaceSlug,
	practiceSlug,
}: {
	workspaceSlug: string;
	practiceSlug: string;
}) {
	const { isAdmin, adminWorkspaceSlug } = useWorkspaceAccess();
	const catalogOptions = listReviewedPracticesOptions({ path: { workspaceSlug } });
	const catalog = useQuery({ ...catalogOptions, staleTime: 0 });
	useQueryReadRefusal(catalogOptions.queryKey, catalog.isError, catalog.error);
	const practice = catalog.data?.find((candidate) => candidate.slug === practiceSlug);
	const guidanceOptions = getPracticeGuidanceOptions({ path: { workspaceSlug, practiceSlug } });
	const guidance = useQuery({
		...guidanceOptions,
		enabled: practice !== undefined && catalog.isSuccess,
		staleTime: 0,
	});
	useQueryReadRefusal(guidanceOptions.queryKey, guidance.isError, guidance.error);
	const failure = combineReadFailures([catalog, practice ? guidance : undefined]);
	return (
		<PracticeDetail
			workspaceSlug={workspaceSlug}
			practiceSlug={practiceSlug}
			canManage={isAdmin && adminWorkspaceSlug === workspaceSlug}
			state={
				failure ??
				(!catalog.isFetchedAfterMount || (practice && !guidance.isFetchedAfterMount)
					? { status: "loading" }
					: { status: "ready", practice, guidance: guidance.data })
			}
		/>
	);
}
