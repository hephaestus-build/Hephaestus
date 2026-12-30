import { Link } from "@tanstack/react-router";
import { type ReactNode, useId } from "react";
import { isAvailableReference } from "@/lib/item-reference";
import { capitalise } from "@/lib/text";
import { ActivityProvider, useActivityGrammar } from "./activity-grammar";
import { requestNoun } from "./activity-kind-defs";
import { repositoryOptions, repositoryNoun } from "./activity-options";

import type { ActivityCoverage, ActivityRepository, ProviderOrigin } from "@/api/types.gen";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { FacetMultiSelect } from "@/components/patterns/results/FacetMultiSelect";
import { FilterToolbar } from "@/components/patterns/results/FilterToolbar";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import { byProvider } from "@/integrations/registry";
import { settingsLink } from "@/lib/commands/settings-pages";

import { coverageNote } from "./activity-coverage";
import { contributionsNote } from "./activity-people-rows";
import type { ActivityPeriod } from "./activity-period";
import { personLevel, type ActivityStackEntry } from "./activity-search";
import {
	ActivityPeopleTable,
	type PeopleOrder,
	type PeopleTableState,
} from "./ActivityPeopleTable";
import { ActivityPeriodPicker } from "./ActivityPeriodPicker";
import { personLevelLink } from "./people-links";
import { PublicPersonDrawer, type PublicPersonDrawerProps } from "./PublicPersonDrawer";

export interface PublicActivityPageProps {
	toolFilter?: ReactNode;
	filtered?: boolean;
	onReset: () => void;
	/** Undefined while the page could not read the workspace at all. */
	workspaceName: string | undefined;
	/** Who reads the page decides how a person on it hides themselves. */
	viewer: { status: "signed-out"; onSignIn: () => void } | { status: "signed-in" };
	period: ActivityPeriod;
	onPeriodChange: (period: ActivityPeriod) => void;
	order: PeopleOrder;
	onOrderChange: (order: PeopleOrder) => void;
	repo: readonly string[];
	onRepoChange: (repo: string[]) => void;
	/** The public repositories to pick from. */
	repositories: readonly Pick<ActivityRepository, "key" | "reference">[];
	coverage: ActivityCoverage | undefined;
	people: PeopleTableState;
	groups?: readonly ProviderOrigin[];
	personSource?: string;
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
	toolFilter,
	filtered,
	onReset,
	workspaceName,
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
	groups,
	personSource,
	updating,
	refreshError,
	detail,
	personActivity,
}: PublicActivityPageProps) {
	const grammar = useActivityGrammar();
	const headingId = useId();

	const noun = repositoryNoun(repositories);
	const coverageText = coverage && coverageNote(coverage, noun);

	const matches =
		people.status === "ready"
			? people.people.people.filter(
					({ person }) =>
						(personSource === undefined ||
							(isAvailableReference(person.reference) &&
								person.reference.origin.sourceKey === personSource)) &&
						detail.stack.some(
							({ target }) => target.kind === "person" && target.login === person.login,
						),
				)
			: [];
	const sections =
		people.status === "ready" && groups && groups.length > 1
			? groups.map((origin) => {
					const adapter = byProvider.get(origin.provider);
					const name = adapter?.name ?? origin.provider;
					const peers = groups.filter((other) => other.provider === origin.provider);
					const sameHost = peers.filter((other) => other.host === origin.host);
					const ordinal = sameHost.indexOf(origin) + 1;
					const tool = sameHost.length > 1 ? `${name} (${ordinal})` : name;
					const rows = people.people.people.filter(
						({ person }) =>
							isAvailableReference(person.reference) &&
							person.reference.origin.sourceKey === origin.sourceKey,
					);
					return {
						origin,
						title:
							peers.length > 1 && origin.host !== undefined ? `${tool} · ${origin.host}` : tool,
						state: {
							status: "ready" as const,
							people: { ...people.people, people: rows },
							stale: people.stale || updating,
						},
						note: undefined,
						change: requestNoun({ adapter }),
					};
				})
			: [
					{
						origin: undefined,
						title: "Activity by person",
						state:
							people.status === "ready" ? { ...people, stale: people.stale || updating } : people,
						note: coverageText,
						change: requestNoun(grammar),
					},
				];
	const options = repositoryOptions(repositories, repo);
	return (
		<PageLayout>
			<PageHeader
				headingId={headingId}
				title={workspaceName === undefined ? "Public activity" : `${workspaceName} activity`}
				description={
					<>
						This page shows work, reviews and issues in public {noun.many}.{" "}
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
								<InlineLink
									render={<Link {...settingsLink("privacy", "public-activity")} />}
									tone="prose"
								>
									your settings
								</InlineLink>
								.
							</>
						)}
					</>
				}
			/>
			<div className="flex flex-col gap-3 sm:flex-row sm:flex-wrap sm:items-center sm:justify-between">
				<FilterToolbar hasFilter={filtered === true || repo.length > 0} onReset={onReset}>
					{toolFilter}
					{(options.length > 1 || repo.length > 0) && (
						<FacetMultiSelect
							title={capitalise(noun.one)}
							options={options}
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
			{groups && groups.length > 1 && coverageText !== undefined && (
				<p className="text-sm text-muted-foreground">{coverageText}</p>
			)}
			{sections.map(({ origin, state, title, note, change }) => (
				<ActivityProvider
					key={origin?.sourceKey ?? "people"}
					value={origin?.provider ?? grammar.adapter?.provider}
				>
					<Section
						size="lg"
						title={title}
						description={
							<>
								{contributionsNote(change)}
								{note !== undefined && ` ${note}`}
							</>
						}
					>
						<ActivityPeopleTable
							state={state}
							audience="public"
							order={order}
							onOrderChange={onOrderChange}
							repo={repo}
							personLink={
								origin
									? ({ login }) => (
											<DetailStackLink
												entry={personLevel(login)}
												levelSearch={{ personSource: origin.sourceKey }}
											/>
										)
									: personLevelLink
							}
							removedFocusId={headingId}
						/>
					</Section>
				</ActivityProvider>
			))}
			<PublicPersonDrawer
				stack={detail.stack}
				onClose={detail.onClose}
				period={period}
				seed={matches.length === 1 ? matches[0]?.person : undefined}
				person={personActivity.person}
				workLog={personActivity.workLog}
				categoryWorkLog={personActivity.categoryWorkLog}
			/>
		</PageLayout>
	);
}
