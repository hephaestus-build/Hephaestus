import { FlaskConicalIcon } from "lucide-react";
import type { ReactNode } from "react";

import type { PracticeTestSummary } from "@/api/types.gen";
import { Section } from "@/components/patterns/page/Section";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { REVIEW_STATUS_DEFS } from "@/components/practice-vocabulary/review-status-defs";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemTitle,
} from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import { formatDateMinute } from "@/lib/dates";
import { formatCostUsd } from "@/lib/money";
import type { PanelState } from "@/lib/panel-state";

interface WorkspacePracticeTestsProps {
	state: PanelState<{ tests: PracticeTestSummary[]; hasNext: boolean }>;
	page: number;
	onPageChange: (page: number) => void;
	onStart: () => void;
	onOpen: (trialId: string) => void;
	/** The outcome slot can only be populated from the read for the person who ran the test. */
	outcome?: ReactNode;
}

export function WorkspacePracticeTests({
	state,
	page,
	onPageChange,
	onStart,
	onOpen,
	outcome,
}: WorkspacePracticeTestsProps) {
	return (
		<Section
			title="Tests"
			actions={
				<Button variant="outline" onClick={onStart}>
					<FlaskConicalIcon aria-hidden />
					Test workflow
				</Button>
			}
		>
			{state.status === "loading" && <Skeleton className="h-24 w-full" />}
			{state.status === "error" && (
				<QueryErrorAlert
					title="Couldn’t load tests"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" &&
				(state.tests.length === 0 ? (
					<EmptyState icon={<FlaskConicalIcon />} title="No tests yet" />
				) : (
					<>
						<ItemGroup variant="outline" aria-label="Test history">
							{state.tests.map((test, index) => (
								<Item
									key={test.ownTrialId ?? `${test.createdAt?.toISOString() ?? "test"}-${index}`}
									variant="row"
									role="listitem"
								>
									<ItemContent>
										<ItemTitle>
											{test.ownTrialId === undefined ? (
												`Version ${test.version ?? "unknown"}`
											) : (
												<InlineLink
													onClick={() => {
														if (test.ownTrialId !== undefined) {
															onOpen(test.ownTrialId);
														}
													}}
												>{`Version ${test.version ?? "unknown"}`}</InlineLink>
											)}
										</ItemTitle>
										{test.createdAt && (
											<ItemDescription>{`Requested ${formatDateMinute(test.createdAt)}`}</ItemDescription>
										)}
									</ItemContent>
									<ItemActions>
										<span className="text-sm text-muted-foreground">
											{formatCostUsd(test.costUsd === undefined ? undefined : Number(test.costUsd))}
										</span>
										<StatusBadge def={definitionFor(REVIEW_STATUS_DEFS, test.status ?? "")} />
									</ItemActions>
								</Item>
							))}
						</ItemGroup>
						{(page > 0 || state.hasNext) && (
							<div className="flex flex-wrap gap-2">
								{page > 0 && (
									<Button variant="outline" onClick={() => onPageChange(page - 1)}>
										Show newer tests
									</Button>
								)}
								{state.hasNext && (
									<Button variant="outline" onClick={() => onPageChange(page + 1)}>
										Show earlier tests
									</Button>
								)}
							</div>
						)}
					</>
				))}
			{outcome}
		</Section>
	);
}
