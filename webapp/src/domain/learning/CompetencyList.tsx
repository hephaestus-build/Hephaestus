import { CircleDashedIcon, GraduationCapIcon } from "lucide-react";
import type { ReactElement, ReactNode, Ref } from "react";

import { cn } from "cn";

import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { CurrentList, CurrentListItem } from "@/components/ui/current-list";
import {
	Item,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemMedia,
	ItemTitle,
} from "@/components/ui/item";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { getGroupVisual, groupInk } from "@/domain/learning/group-visuals";
import type { LoadState } from "@/lib/panel-state";

import { entryIcon } from "./learning-entry";

interface ListedOutcome {
	key: string;
	name: string;
	/** What stands at the end of its row, such as counts. */
	evidence?: ReactNode;
}

interface ListedCompetency extends ListedOutcome {
	summary: string;
	icon: string | null;
	color: string | null;
	/** What exactly someone learns in it. A learning outcome can stand under two competencies. */
	outcomes: readonly ListedOutcome[];
}

export interface CompetencyListProps {
	/** In the order of the workspace. */
	competencies: readonly ListedCompetency[];
	/** A row after the competencies, for what belongs to none of them. */
	other?: { name: string; summary: string; evidence?: ReactNode; link: ReactElement };
	/** The link that opens a competency or a learning outcome, without its text. */
	entryLink: (key: string) => ReactElement;
	/** What is open over the page. Its row stays marked. */
	open?: OpenRow;
	/** What the reader can expect here before the workspace has competencies. */
	emptyText: string;
	state: LoadState;
	/** A `useFocusOnLeave` ref for Retry, so that focus has a place after the list loads. */
	retryRef?: Ref<HTMLButtonElement>;
}

/**
 * What is open over the page: a competency, one of its learning outcomes, or the row after
 * the competencies.
 */
export type OpenRow = { competency: string; outcome?: string } | "other";

// JSON keeps each row apart from every other one, whatever its keys are.
const OTHER_ROW = "other";
const rowOf = (competency: string, outcome?: string) => JSON.stringify([competency, outcome]);

function currentRow(open?: OpenRow) {
	if (open === undefined) {
		return;
	}
	return open === "other" ? OTHER_ROW : rowOf(open.competency, open.outcome);
}

/** The icon of a competency in its own color. */
export function CompetencyMark({
	icon,
	color,
	className,
}: Pick<ListedCompetency, "icon" | "color"> & { className?: string }) {
	const { Icon, pill } = getGroupVisual(icon, color);
	return <Icon aria-hidden className={cn(groupInk(pill), className)} />;
}

const OutcomeIcon = entryIcon({ kind: "OUTCOME", type: "LEARNING_OUTCOME" });

/** The inside of a row for a learning outcome. */
function OutcomeRow({ name, evidence }: Pick<ListedOutcome, "name" | "evidence">) {
	return (
		<>
			<ItemMedia variant="icon">
				<OutcomeIcon aria-hidden />
			</ItemMedia>
			<ItemContent className="basis-56">
				<ItemTitle>{name}</ItemTitle>
			</ItemContent>
			{/* On a phone the counts stand below the name, in line with it. */}
			<div className="max-sm:basis-full max-sm:ps-6.5 sm:ms-auto">{evidence}</div>
		</>
	);
}

/** The learning outcomes of one competency, in its level. Each one opens its own level. */
export function OutcomeList({
	outcomes,
	entryLink,
}: { outcomes: readonly ListedOutcome[] } & Pick<CompetencyListProps, "entryLink">) {
	return (
		<ItemGroup variant="outline" render={<ul aria-label="Learning outcomes" />}>
			{outcomes.map(({ key, name, evidence }) => (
				<li key={key}>
					<Item render={entryLink(key)} variant="row" size="sm">
						<OutcomeRow name={name} evidence={evidence} />
					</Item>
				</li>
			))}
		</ItemGroup>
	);
}

// The bar on the row whose level is open over the page.
const OPEN_BAR = "absolute inset-y-2 start-0 w-0.5 rounded-full";

function Row({
	itemId,
	name,
	summary,
	mark,
	evidence,
	link,
	children,
}: {
	itemId: string;
	name: string;
	summary: string;
	mark: ReactElement;
	evidence: ReactNode;
	link: ReactElement;
	/** The learning outcomes of a competency, under its row. */
	children?: ReactNode;
}) {
	return (
		<CurrentListItem itemId={itemId} className="group/competency">
			{/* The link is the row, so all of it is one target. */}
			<Item render={link} className="relative">
				<span aria-hidden className={cn(OPEN_BAR, "group-data-current/competency:bg-brand")} />
				<ItemMedia variant="icon">{mark}</ItemMedia>
				<ItemContent className="basis-56">
					<ItemTitle>{name}</ItemTitle>
					<ItemDescription>{summary}</ItemDescription>
				</ItemContent>
				{/* On a phone the counts stand below the text, in line with it. The ring repeats them, so it goes. */}
				<div className="flex items-center gap-3 max-sm:basis-full max-sm:ps-7 sm:ms-auto">
					{evidence}
				</div>
			</Item>
			{children}
		</CurrentListItem>
	);
}

const LOADING_ROWS = ["first", "second", "third", "fourth"];

/**
 * Every competency of the workspace as one row, with its learning outcomes under it. A row opens
 * the competency or the learning outcome. The list has no status of its own: each row shows what the
 * caller gives it, such as the counts of Reviews.
 */
export function CompetencyList({
	competencies,
	other,
	entryLink,
	open,
	emptyText,
	state,
	retryRef,
}: CompetencyListProps) {
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				{...state}
				title="We could not load the competencies"
				retrySubject="competencies"
				retryRef={retryRef}
			/>
		);
	}
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Loading competencies">
				<ItemGroup variant="outline">
					{LOADING_ROWS.map((row) => (
						<Item key={row} variant="row">
							<Skeleton className="size-4 rounded-sm" />
							<ItemContent className="gap-1.5">
								<Skeleton className="h-4 w-44" />
								<Skeleton className="h-4 w-72 max-w-full" />
							</ItemContent>
							<Skeleton className="size-9 rounded-full" />
						</Item>
					))}
				</ItemGroup>
			</LoadingRegion>
		);
	}
	if (competencies.length === 0 && other === undefined) {
		return (
			<EmptyState
				icon={<GraduationCapIcon />}
				title="No competencies yet"
				description={emptyText}
			/>
		);
	}
	return (
		<CurrentList
			currentId={currentRow(open)}
			render={<ItemGroup variant="outline" render={<ul aria-label="Competencies" />} />}
		>
			{competencies.map(({ key, name, summary, icon, color, evidence, outcomes }) => (
				<Row
					key={key}
					itemId={rowOf(key)}
					name={name}
					summary={summary}
					mark={<CompetencyMark icon={icon} color={color} />}
					evidence={evidence}
					link={entryLink(key)}
				>
					{outcomes.length > 0 && (
						<ul
							aria-label={`Learning outcomes of ${name}`}
							className="flex flex-col ps-8 pe-1 pb-2 max-sm:ps-4"
						>
							{outcomes.map((outcome) => (
								<CurrentListItem
									key={outcome.key}
									itemId={rowOf(key, outcome.key)}
									className="group/outcome"
								>
									<Item render={entryLink(outcome.key)} size="sm" className="relative">
										<span
											aria-hidden
											className={cn(OPEN_BAR, "group-data-current/outcome:bg-brand")}
										/>
										<OutcomeRow name={outcome.name} evidence={outcome.evidence} />
									</Item>
								</CurrentListItem>
							))}
						</ul>
					)}
				</Row>
			))}
			{other !== undefined && (
				<Row
					itemId={OTHER_ROW}
					name={other.name}
					summary={other.summary}
					mark={<CircleDashedIcon aria-hidden />}
					evidence={other.evidence}
					link={other.link}
				/>
			)}
		</CurrentList>
	);
}
