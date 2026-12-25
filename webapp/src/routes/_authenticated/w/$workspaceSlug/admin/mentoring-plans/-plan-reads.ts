import {
	queryOptions,
	useQueries,
	useQuery,
	useQueryClient,
	type UseQueryResult,
} from "@tanstack/react-query";

import {
	getMentoringPlanQueryKey,
	listMembershipsOptions,
	previewMentoringPlanQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { previewMentoringPlan } from "@/api/sdk.gen";
import type { MentoringPlan } from "@/api/types.gen";
import type { PlanAudienceDialogProps } from "@/areas/mentor/admin/plans/PlanAudienceDialog";
import type { PlanPreviewState } from "@/areas/mentor/admin/plans/PlanPreview";
import { combineReadFailures, panelState, readRetry } from "@/components/common/panel-state";
import { firstNonBlank } from "@/lib/text";

interface PlanPath {
	workspaceSlug: string;
	planId: string;
}

/**
 * The preview of one revision of the draft. The server previews the draft that it holds now, so an answer
 * for another revision means that the plan on the page is old: the page then reads the plan again.
 */
export function usePlanPreview(
	path: PlanPath,
	plan: MentoringPlan | undefined,
	read: UseQueryResult<MentoringPlan, unknown>,
): PlanPreviewState {
	const queryClient = useQueryClient();
	const revision = plan?.revision;
	const problems = plan !== undefined && plan.problems.length > 0;
	const preview = useQuery(
		queryOptions({
			// oxlint-disable-next-line hephaestus/no-manual-query-key -- The generated key, with the revision that the answer has to match.
			queryKey: [...previewMentoringPlanQueryKey({ path }), revision],
			queryFn: async ({ signal }) => {
				const { data } = await previewMentoringPlan({ path, signal, throwOnError: true });
				if (data.revision !== revision) {
					void queryClient.invalidateQueries({ queryKey: getMentoringPlanQueryKey({ path }) });
				}
				return data;
			},
			enabled: plan !== undefined && !problems,
		}),
	);
	if (problems) {
		return { status: "problems" };
	}
	// The preview waits for a newer plan, and the read of that plan failed.
	if (read.isError && preview.data !== undefined && preview.data.revision !== revision) {
		return { status: "error", error: read.error, ...readRetry(read) };
	}
	return panelState(preview, ({ revision: shown, timelines }) =>
		shown === revision ? { status: "ready" as const, timelines } : { status: "loading" as const },
	);
}

/** The server's largest page. The list is read whole, because a plan can name any current member. */
const PAGE_SIZE = 100;

const NAMEABLE: ReadonlySet<string> = new Set(["ACTIVE", "UNCLAIMED"]);

/** Every current member whom a plan can name, also before their first sign-in, once `enabled`. */
export function usePlanMembers(
	workspaceSlug: string,
	enabled: boolean,
): PlanAudienceDialogProps["members"] {
	const pageOf = (page: number) => ({
		...listMembershipsOptions({ path: { workspaceSlug }, query: { page, size: PAGE_SIZE } }),
		enabled,
	});
	const first = useQuery(pageOf(0));
	const later = useQueries({
		queries: Array.from({ length: Math.max(0, (first.data?.totalPages ?? 1) - 1) }, (_, index) =>
			pageOf(index + 1),
		),
	});
	const pages = [first, ...later];
	const failure = combineReadFailures(pages);
	if (failure !== undefined) {
		return failure;
	}
	if (pages.some((page) => page.data === undefined)) {
		return { status: "loading" };
	}
	return {
		status: "ready",
		members: pages
			.flatMap((page) => page.data?.content ?? [])
			.filter(({ leftAt, account }) => leftAt === null && NAMEABLE.has(account.status))
			.map(({ account }) => {
				const login = firstNonBlank(...account.identities.map((identity) => identity.login));
				return {
					accountId: account.id,
					name: firstNonBlank(account.displayName, login) ?? account.id,
					login,
					signedIn: account.status === "ACTIVE",
				};
			}),
	};
}
