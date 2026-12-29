import { Link } from "@tanstack/react-router";
import { CircleAlert, Shapes } from "lucide-react";
import { useRef, type RefObject } from "react";
import type {
	Catalog,
	CatalogGroup,
	CatalogPractice,
	PracticeDefinitionOptions,
} from "@/api/types.gen";
import { definitionDifferences } from "@/areas/practices/admin/practices/practice-definition-fields";
import { PracticeChange } from "@/areas/practices/admin/practices/PracticeChange";
import { PracticeDefinitionFieldValue } from "@/areas/practices/admin/practices/PracticeDefinitionFieldValue";
import { WorkspacePracticeDefinitionPreview } from "@/areas/practices/admin/practices/WorkspacePracticeDefinitionPreview";
import { describeCatalogWorkflow } from "@/areas/practices/vocabulary/catalog-workflow";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import { Section } from "@/components/patterns/page/Section";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { equalDraftValues } from "@/lib/equal-draft-values";
import { itemKindIcon, itemKindLabel } from "@/lib/item-kinds";
import { formatNumber } from "@/lib/numbers";
import { PRACTICE_DEFINITION_FIELDS } from "@/lib/practice-definition";
import { hasText } from "@/lib/text";
import { catalogEntryCopy, needsReview } from "./catalog-entry-state";
import { filterCatalog } from "./catalog-filter";
import { type CatalogSearch, catalogPracticeLevel, catalogGroupLevel } from "./catalog-search";
import { CatalogEntryBadges } from "./CatalogEntryBadges";
import { CatalogFilters } from "./CatalogFilters";
import { groupVersionFields } from "./hephaestus-version-fields";

type Entry = CatalogPractice | CatalogGroup;
interface CatalogReaderProps {
	catalog: Catalog;
	options: PracticeDefinitionOptions;
	search: CatalogSearch;
	onSearchChange: (search: CatalogSearch) => void;
	keeping?: Entry;
	onKeep: (entry: Entry) => void;
}

export function CatalogReader({
	catalog,
	options,
	search,
	onSearchChange,
	keeping,
	onKeep,
}: CatalogReaderProps) {
	const { groups, practices } = catalog;
	const { visibleGroups, visiblePractices } = filterCatalog(groups, practices, search);
	const updates = [...groups, ...practices].filter(needsReview);
	const currentGroups = new Set(groups.map((group) => group.slug));
	const unassigned = visiblePractices.filter(
		(practice) => !hasText(practice.groupSlug) || !currentGroups.has(practice.groupSlug),
	);
	const buckets = [
		...visibleGroups.map((group) => ({
			group,
			entries: visiblePractices.filter((practice) => practice.groupSlug === group.slug),
		})),
		...(unassigned.length > 0 ? [{ group: null, entries: unassigned }] : []),
	];
	const heading = useRef<HTMLHeadingElement>(null);
	if (groups.length === 0 && practices.length === 0) {
		return (
			<EmptyState
				headingLevel={2}
				title="The catalog is empty"
				description="Open Manage to create the first group or practice."
				icon={<Shapes aria-hidden />}
			/>
		);
	}
	return (
		<>
			{updates.length > 0 && (
				<Collapsible
					open={search.review === true}
					onOpenChange={(open) =>
						onSearchChange(open ? { review: true } : { ...search, review: undefined })
					}
				>
					<h2>
						<CollapsibleSummary>
							<CircleAlert aria-hidden className="size-4 text-warning" />
							{formatNumber(updates.length)} {updates.length === 1 ? "update" : "updates"} from
							Hephaestus
						</CollapsibleSummary>
					</h2>
					<CollapsibleContent>
						<div className="divide-y rounded-xl border bg-card">
							{updates.map((entry, index) => {
								const practice = "definition" in entry;
								const name = practice ? entry.definition.name : entry.name;
								const kind = practice ? "practice" : "group";
								const copy = catalogEntryCopy(entry, kind);
								const action = practice ? "Choose changes" : "Review group update";
								const target = practice
									? catalogPracticeLevel(entry.slug)
									: catalogGroupLevel(entry.slug);
								const pending =
									keeping?.slug === entry.slug && "definition" in keeping === practice;
								return (
									<Collapsible
										key={kind + entry.slug}
										defaultOpen={index === 0}
										className="mx-4 my-2 min-w-0"
									>
										<div className="flex flex-wrap items-center justify-between gap-x-4">
											<CollapsibleSummary>{name}</CollapsibleSummary>
											<span className="inline-flex items-center gap-1.5 text-sm text-warning">
												<CircleAlert aria-hidden className="size-4 shrink-0" />
												{copy.label}
											</span>
										</div>
										<CollapsibleContent>
											<div className="space-y-4 py-3 text-sm">
												{entry.shipped === null && <p>{copy.detail}</p>}{" "}
												{practice ? (
													<PracticeComparison practice={entry} options={options} />
												) : (
													<GroupComparison group={entry} />
												)}
												<div className="flex flex-wrap gap-2">
													<Button
														size="sm"
														variant="outline"
														render={
															<Link
																to="/admin/catalog/manage"
																search={{ ...search, ...detailSearch(target) }}
															/>
														}
													>
														{entry.state === "NO_LONGER_SHIPPED" ? "Manage entry" : action}
													</Button>
													<KeepVersion
														entry={entry}
														heading={heading}
														pending={pending}
														disabled={keeping !== undefined}
														onKeep={onKeep}
													/>
												</div>
											</div>
										</CollapsibleContent>
									</Collapsible>
								);
							})}
						</div>
					</CollapsibleContent>
				</Collapsible>
			)}
			<Section headingRef={heading} title="Practices by group">
				<CatalogFilters search={search} practices={practices} onSearchChange={onSearchChange} />
				{buckets.length === 0 ? (
					<EmptyState
						title="No matches"
						action={
							<Button variant="outline" onClick={() => onSearchChange({})}>
								Clear search and filters
							</Button>
						}
					/>
				) : (
					<div className="divide-y">
						{buckets.map(({ group, entries }) => (
							<Collapsible key={group?.slug ?? ""} defaultOpen className="my-2">
								<div className="flex flex-wrap items-center justify-between gap-x-3">
									<CollapsibleSummary>{group?.name ?? "Unassigned"}</CollapsibleSummary>
									<div className="ms-5 flex flex-wrap items-center gap-2 text-sm text-muted-foreground sm:ms-0">
										{group && <CatalogEntryBadges status={group} kind="group" />}
										{entries.length > 0 && (
											<span className="tabular-nums">
												{formatNumber(entries.filter((entry) => entry.offered).length)} of{" "}
												{formatNumber(entries.length)} included
											</span>
										)}
									</div>
								</div>
								<CollapsibleContent>
									{group && hasText(group.description) && (
										<p className="ms-5 mb-2 text-sm text-muted-foreground">{group.description}</p>
									)}
									{entries.length === 0 && (
										<p className="ms-5 text-sm text-muted-foreground">
											{practices.some((practice) => practice.groupSlug === group?.slug)
												? "No matching practices"
												: "No practices here"}
										</p>
									)}
									{entries.map((practice) => {
										const Icon = itemKindIcon(practice.kind);
										const missing = hasText(practice.groupSlug) && group === null;
										const parentReason = missing
											? "Group no longer exists"
											: "Excluded because its group is excluded";
										const reason =
											practice.blockedReason ??
											(missing || (!practice.excluded && !practice.offered)
												? parentReason
												: undefined);
										return (
											<Collapsible key={practice.slug} className="my-1 ms-5">
												<div className="grid grid-cols-[minmax(0,1fr)_auto] items-center gap-x-2 gap-y-1 text-sm sm:grid-cols-[minmax(0,1fr)_12rem_5rem] sm:gap-x-4">
													<div className="col-span-full flex flex-wrap items-center gap-x-2 gap-y-1 ps-5 sm:col-span-1">
														<CollapsibleSummary className="-ms-5">
															{practice.definition.name}
														</CollapsibleSummary>
														{needsReview(practice) && (
															<CatalogEntryBadges status={practice} kind="practice" />
														)}
													</div>
													<span className="ms-5 flex items-center gap-2 text-muted-foreground sm:ms-0">
														<Icon aria-hidden className="size-4 shrink-0" />
														{itemKindLabel(practice.kind)}
													</span>
													<span className="text-end text-muted-foreground">
														{practice.offered ? "Included" : "Excluded"}
													</span>
												</div>
												{hasText(reason) && (
													<p className="ms-5 text-sm text-muted-foreground">{reason}</p>
												)}
												<CollapsibleContent>
													<div className="ms-5 max-w-3xl space-y-4 py-4">
														<p className="text-sm text-muted-foreground">
															{catalogEntryCopy(practice, "practice").label}
														</p>
														<WorkspacePracticeDefinitionPreview
															slug={practice.slug}
															kind={practice.kind}
															definition={practice.definition}
															options={options}
															workflowPackage={practice.workflowPackage}
														/>
													</div>
												</CollapsibleContent>
											</Collapsible>
										);
									})}
								</CollapsibleContent>
							</Collapsible>
						))}
					</div>
				)}
			</Section>
		</>
	);
}

function KeepVersion({
	entry,
	heading,
	pending,
	disabled,
	onKeep,
}: {
	entry: Entry;
	heading: RefObject<HTMLHeadingElement | null>;
	pending: boolean;
	disabled: boolean;
	onKeep: (entry: Entry) => void;
}) {
	const ref = useFocusOnLeave(heading);
	const keepLabel = entry.state === "NO_LONGER_SHIPPED" ? "Keep as custom" : "Keep saved version";
	return (
		<Button
			ref={ref}
			size="sm"
			variant="ghost"
			pending={pending}
			disabled={disabled && !pending}
			onClick={() => onKeep(entry)}
		>
			{pending ? "Keeping saved version…" : keepLabel}
		</Button>
	);
}

function PracticeComparison({
	practice,
	options,
}: {
	practice: CatalogPractice;
	options: PracticeDefinitionOptions;
}) {
	const { definition, shipped, workflowPackage, shippedWorkflowPackage } = practice;
	if (!shipped) {
		return null;
	}
	const itemType = options.itemTypes.find((type) => type.kind === practice.kind);
	const fields = definitionDifferences(definition, shipped);
	const workflowChanged = !equalDraftValues(workflowPackage, shippedWorkflowPackage);
	if (fields.length === 0 && !workflowChanged) {
		return <p>Open the update to check the release details.</p>;
	}
	return (
		<div className="divide-y">
			{fields.map((field) => (
				<PracticeChange
					key={field}
					label={PRACTICE_DEFINITION_FIELDS[field].label}
					versions={[
						{
							label: "In the catalog",
							value: (
								<PracticeDefinitionFieldValue
									itemType={itemType}
									definition={definition}
									field={field}
								/>
							),
						},
						{
							label: "From Hephaestus",
							value: (
								<PracticeDefinitionFieldValue
									itemType={itemType}
									definition={shipped}
									field={field}
								/>
							),
						},
					]}
				/>
			))}
			{workflowChanged && (
				<PracticeChange
					label="Workflow"
					versions={[
						{
							label: "In the catalog",
							value: describeCatalogWorkflow(workflowPackage, definition.reviewedBy.by),
						},
						{
							label: "From Hephaestus",
							value: describeCatalogWorkflow(shippedWorkflowPackage, shipped.reviewedBy.by),
						},
					]}
				/>
			)}
		</div>
	);
}

function GroupComparison({ group }: { group: CatalogGroup }) {
	if (!group.shipped) {
		return null;
	}
	const saved = groupVersionFields(group);
	return (
		<div className="divide-y">
			{groupVersionFields(group.shipped).map(({ label, value }) => {
				const previous = saved.find((field) => field.label === label)?.value;
				return previous === value ? null : (
					<PracticeChange
						key={label}
						label={label}
						versions={[
							{ label: "In the catalog", value: previous },
							{ label: "From Hephaestus", value },
						]}
					/>
				);
			})}
		</div>
	);
}
