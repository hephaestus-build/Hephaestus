import { Link } from "@tanstack/react-router";
import { lazy, Suspense, useId } from "react";

import type { ActivityCoverage, ActivityRepository } from "@/api/types.gen";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { FacetMultiSelect } from "@/components/patterns/results/FacetMultiSelect";
import { FilterToolbar } from "@/components/patterns/results/FilterToolbar";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import { ITEM_KIND, itemKindNoun } from "@/lib/item-kinds";
import { getProviderTerms, type ProviderType } from "@/lib/provider/provider-terms";

import { coverageNote } from "./activity-coverage";
import { contributionsNote } from "./activity-people-rows";
import type { ActivityPeriod } from "./activity-period";
import type { ActivityStackEntry } from "./activity-search";
import {
	ActivityPeopleTable,
	type PeopleOrder,
	type PeopleTableState,
} from "./ActivityPeopleTable";
import { ActivityPeriodPicker } from "./ActivityPeriodPicker";
import { personLevelLink } from "./people-links";
import type { PublicPersonDrawerProps } from "./PublicPersonDrawer";

const PublicPersonDrawer = lazy(async () => {
	const { PublicPersonDrawer: Component } = await import("./PublicPersonDrawer");
	return { default: Component };
});

export interface PublicActivityPageProps {
	/** Undefined while the page could not read the workspace at all. */
	workspaceName: string | undefined;
	providerType: ProviderType;
	/** Who reads the page decides how a person on it hides themselves. */
	viewer: { status: "signed-out"; onSignIn: () => void } | { status: "signed-in" };
	period: ActivityPeriod;
	onPeriodChange: (period: ActivityPeriod) => void;
	order: PeopleOrder;
	onOrderChange: (order: PeopleOrder) => void;
	repo: readonly string[];
	onRepoChange: (repo: string[]) => void;
	/** The public repositories to pick from. */
	repositories: readonly Pick<ActivityRepository, "key">[];
	coverage: ActivityCoverage | undefined;
	people: PeopleTableState;
	/** Activity is updating, and the page still shows its last successful figures. */
	updating: boolean;
	/** A failed repeat of this same range, while its last successful figures remain visible. */
	refreshError?: { error: unknown; onRetry: () => void; pending: boolean };
	/** The person levels the URL opens over the page, and how each closes. */
	detail: { stack: ActivityStackEntry[]; onClose: (depth: number) => void };
	personActivity: Pick<PublicPersonDrawerProps, "person" | "workLog" | "categoryWorkLog">;
}

/**
 * What anyone can see of a workspace that publishes its activity: who contributed to its public
 * repositories in a period, in the table that members see, with only what the public page carries.
 */
export function PublicActivityPage({
	workspaceName,
	providerType,
	viewer,
	period,
	onPeriodChange,
	order,
	onOrderChange,
	repo,
	onRepoChange,
	repositories,
	coverage,
	people,
	updating,
	refreshError,
	detail,
	personActivity,
}: PublicActivityPageProps) {
	const headingId = useId();
	const terms = getProviderTerms(providerType);
	const pullRequests = itemKindNoun(ITEM_KIND.pullRequest, 2, providerType);
	const note = coverage && coverageNote(coverage);
	// A repository the URL names but the workspace does not list stays in the picker, so it can be cleared.
	const repositoryKeys = [...new Set([...repositories.map(({ key }) => key), ...repo])];
	return (
		<PageLayout>
			<PageHeader
				headingId={headingId}
				title={workspaceName === undefined ? "Public activity" : `${workspaceName} activity`}
				description={
					<>
						This page shows {pullRequests}, reviews and issues in public{" "}
						{terms.repositories.toLowerCase()}.{" "}
						{viewer.status === "signed-out" ? (
							<>
								On this page?{" "}
								<InlineLink onClick={viewer.onSignIn} tone="prose">
									Sign in
								</InlineLink>{" "}
								to hide yourself.
							</>
						) : (
							<>
								On this page? Hide yourself in{" "}
								<InlineLink render={<Link to="/settings" hash="public-activity" />} tone="prose">
									Your settings
								</InlineLink>
								.
							</>
						)}
					</>
				}
			/>
			<div className="flex flex-col gap-3 sm:flex-row sm:flex-wrap sm:items-center sm:justify-between">
				<FilterToolbar hasFilter={repo.length > 0} onReset={() => onRepoChange([])}>
					{repositoryKeys.length > 1 && (
						<FacetMultiSelect
							title="Repository"
							options={repositoryKeys.map((key) => ({ value: key, label: key }))}
							selected={repo}
							onChange={(repos) => onRepoChange(repos)}
						/>
					)}
				</FilterToolbar>
				<ActivityPeriodPicker period={period} onPeriodChange={onPeriodChange} updating={updating} />
			</div>
			{refreshError !== undefined && (
				<QueryErrorAlert title="We could not refresh activity" {...refreshError} />
			)}
			<Section
				size="lg"
				title="Activity by person"
				description={
					<>
						{contributionsNote(providerType)}
						{note !== undefined && ` ${note}`}
					</>
				}
			>
				<ActivityPeopleTable
					state={
						people.status === "ready" ? { ...people, stale: people.stale || updating } : people
					}
					providerType={providerType}
					audience="public"
					order={order}
					onOrderChange={onOrderChange}
					repo={repo}
					personLink={personLevelLink}
					removedFocusId={headingId}
				/>
			</Section>
			{detail.stack.length > 0 && (
				<Suspense fallback={null}>
					<PublicPersonDrawer
						stack={detail.stack}
						onClose={detail.onClose}
						providerType={providerType}
						period={period}
						seed={
							people.status === "ready"
								? people.people.people.find(({ person }) =>
										detail.stack.some(
											({ target }) => target.kind === "person" && target.login === person.login,
										),
									)?.person
								: undefined
						}
						person={personActivity.person}
						workLog={personActivity.workLog}
						categoryWorkLog={personActivity.categoryWorkLog}
					/>
				</Suspense>
			)}
		</PageLayout>
	);
}
