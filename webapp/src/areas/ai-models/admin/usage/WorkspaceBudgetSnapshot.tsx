import { Link } from "@tanstack/react-router";

import { PURSE_DEFS } from "@/areas/ai-models/vocabulary/purse-defs";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardTitle } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";
import { workspaceAdminEntries } from "@/lib/commands/admin-pages";
import { formatCapUsd, formatCostUsd } from "@/lib/money";

import { CapMeter } from "./CapMeter";
import {
	formatMonthLabel,
	projectBudget,
	purseCap,
	pursesOf,
	unmeasuredOf,
	unmeasuredSpendText,
} from "./usage-utils";
import type { UsageView } from "./WorkspaceLlmUsagePage";

export function WorkspaceBudgetSnapshot({
	workspaceSlug,
	view,
	now,
}: {
	workspaceSlug: string;
	view: UsageView;
	now: Date;
}) {
	const report = view.status === "ready" ? view.report : undefined;
	const usage = workspaceAdminEntries({ workspaceSlug, isOwner: false })
		.flatMap(({ pages }) => pages)
		.find(({ id }) => id === "workspace-ai-usage")?.link;
	return (
		<Section
			title="AI spending"

			actions={
				<Button size="sm" variant="outline" render={<Link {...usage} />}>
					Open usage
				</Button>
			}
		>
			{view.status === "error" && (
				<QueryErrorAlert
					title="We could not load AI spending"
					error={view.error}
					pending={view.pending}
					onRetry={view.onRetry}
				/>
			)}
			{view.status === "loading" && (
				<div role="status" aria-busy="true">
					<Skeleton className="h-24 w-full" />
					<span className="sr-only">Loading AI spending</span>
				</div>
			)}
			{report && (
				<div className="@container grid gap-3">
					{pursesOf(report).map((purse) => {
						const { label } = PURSE_DEFS[purse];
						const { spendUsd, capUsd, paused, choice, verdict } = purseCap(report, purse);
						const unmeasured = unmeasuredOf(report, purse);
						const pace =
							verdict === "WITHIN" && unmeasured.calls === 0 && report.unpricedEventCount === 0
								? projectBudget(spendUsd, capUsd, report.month, now)
								: null;
						return (
							<Card key={purse} size="sm">
								<CardContent>
									<div className="grid items-center gap-3 @2xl:grid-cols-[1fr_2fr_1.5fr] @2xl:gap-6">
										<div className="space-y-1">
											<CardTitle>{label}</CardTitle>
											<p className="text-sm text-muted-foreground">
												{formatMonthLabel(report.month)}
											</p>
										</div>
										<div className="space-y-2">
											<p className="text-sm">
												<strong className="tabular-nums">{formatCostUsd(spendUsd)}</strong>{" "}
												{capUsd === undefined ? "spent" : `of ${formatCapUsd(capUsd)}`}
											</p>
											{capUsd !== undefined && (
												<CapMeter
													spendUsd={spendUsd}
													capUsd={capUsd}
													paused={paused}
													label={`${label} budget used`}
												/>
											)}
										</div>
										<div className="space-y-1 empty:hidden">
											{choice === "NOT_CHOSEN" && (
												<p className="text-sm text-muted-foreground">
													A budget has not been chosen.
												</p>
											)}
											{verdict === "UNVERIFIABLE" && (
												<p className="text-sm text-muted-foreground">
													Some calls have unavailable costs.
												</p>
											)}
											{unmeasured.calls > 0 && (
												<p className="text-sm text-muted-foreground">
													{unmeasuredSpendText(unmeasured)}
												</p>
											)}
											{pace && (
												<p className="text-sm text-muted-foreground">
													{formatCostUsd(pace.projectedMonthEndUsd)} at this pace by month end.
													{pace.reachedOn && (
														<>
															{" "}
															The budget may run out <RelativeTime value={pace.reachedOn} />.
														</>
													)}
												</p>
											)}
										</div>
									</div>
								</CardContent>
							</Card>
						);
					})}
				</div>
			)}
		</Section>
	);
}
