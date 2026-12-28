import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";
import { ArrowRight } from "lucide-react";
import { useEffect, useRef } from "react";

import {
	getMyHomeActivityQueryKey,
	listMyHomePlansQueryKey,
	markOwnPlanSeenMutation,
} from "@/api/@tanstack/react-query.gen";
import type { HomePlan, HomePlans } from "@/api/types.gen";
import { InlineLink } from "@/components/ui/inline-link";

export function PlanStepLink({ row, label }: { row: HomePlan; label: string }) {
	return (
		<InlineLink
			tone="action"
			render={
				<Link
					to="/w/$workspaceSlug/plans/$planId"
					params={{ workspaceSlug: row.workspace.slug, planId: row.plan.id }}
					search={{ step: row.nextMilestone ?? undefined }}
				/>
			}
		>
			{label}
			<ArrowRight className="size-3.5 shrink-0" aria-hidden />
		</InlineLink>
	);
}

const publicationKey = (plan: HomePlan["plan"]) => `${plan.id}/${plan.publishedVersion}`;

export function useSeenPlans(rows: readonly HomePlan[]) {
	const queryClient = useQueryClient();
	const mark = useMutation(markOwnPlanSeenMutation()).mutateAsync;
	const displayed = useRef(new Set<string>());
	useEffect(() => {
		const publications = rows.filter(({ plan }) => {
			const key = publicationKey(plan);
			if (!plan.homeNew || displayed.current.has(key)) {
				return false;
			}
			displayed.current.add(key);
			return true;
		});
		if (publications.length === 0) {
			return;
		}
		void Promise.allSettled(
			publications.map(async ({ workspace, plan }) => {
				await mark({
					path: { workspaceSlug: workspace.slug, planId: plan.id, version: plan.publishedVersion },
				});
				return publicationKey(plan);
			}),
		).then((results) => {
			const seen = new Set(
				results.flatMap((result) => (result.status === "fulfilled" ? [result.value] : [])),
			);
			if (seen.size > 0) {
				queryClient.setQueryData<HomePlans>(
					listMyHomePlansQueryKey(),
					(current) =>
						current && {
							...current,
							plans: current.plans.map((row) =>
								seen.has(publicationKey(row.plan))
									? { ...row, plan: { ...row.plan, homeNew: false } }
									: row,
							),
						},
				);
				void queryClient.invalidateQueries({ queryKey: getMyHomeActivityQueryKey() });
			}
		});
	}, [rows, mark, queryClient]);
}
