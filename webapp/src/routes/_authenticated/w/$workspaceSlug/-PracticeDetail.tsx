import { useQuery } from "@tanstack/react-query";
import {
	getPracticeGuidanceOptions,
	listReviewedPracticesOptions,
} from "@/api/@tanstack/react-query.gen";
import { CreatePracticeRequestSchema } from "@/api/schemas.gen";
import { PracticeDetail } from "@/areas/practices/practice-guidance/PracticeDetail";
import type { DetailAddress, DetailView } from "@/components/patterns/details/DetailBoundary";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { combineReadFailures } from "@/lib/panel-state";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

const { slug } = CreatePracticeRequestSchema.properties;
const pattern = new RegExp(slug.pattern, "u");

export function validPracticeSlug(value: string) {
	return value.length <= slug.maxLength && pattern.test(value);
}

export function practiceDetail(
	address: DetailAddress,
	workspaceSlug: string,
	practicesEnabled: boolean,
): DetailView | undefined {
	const prefix = `/w/${encodeURIComponent(workspaceSlug)}/practices/`;
	if (
		!practicesEnabled ||
		!address.pathname.startsWith(prefix) ||
		address.hash !== "" ||
		Object.keys(address.search).length > 0
	) {
		return;
	}
	const practiceSlug = address.pathname.slice(prefix.length);
	if (!validPracticeSlug(practiceSlug)) {
		return;
	}
	return {
		title: "Practice",
		content: <PracticeRead workspaceSlug={workspaceSlug} practiceSlug={practiceSlug} />,
	};
}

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
