import { ArchiveIcon, ClockIcon } from "lucide-react";
import { type ReactElement, type ReactNode, type Ref, useRef } from "react";

import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { Section } from "@/components/patterns/page/Section";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { DrawerBody } from "@/components/ui/drawer";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemGroup,
	ItemMedia,
	ItemTitle,
} from "@/components/ui/item";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Separator } from "@/components/ui/separator";
import { Skeleton } from "@/components/ui/skeleton";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import type { LoadState } from "@/lib/panel-state";
import { countOf } from "@/lib/text";

import { entryIcon, entryLabel, type EntryRef } from "./learning-entry";

/** An outcome, an activity or a resource of Learning, as its level shows it. */
export interface LearningEntryView extends EntryRef {
	summary: string;
	/** An archived one still opens, because earlier Checks and Findings name it. */
	archived: boolean;
	/** How a person notices that an activity worked. */
	doneWhen: string | null;
	/** About how long an activity takes. */
	minutes: number | null;
	/** What it helps with: the competencies of a learning outcome, or what an activity is for. */
	helpsWith: readonly EntryRef[];
	/**
	 * The activities and resources that help with it, in the order of the workspace. A competency
	 * also has those of its learning outcomes.
	 */
	helpedBy: readonly EntryRef[];
}

/** What Reviews say about the entry, in parts. The level decides where each one stands. */
interface EntryEvidenceParts {
	/** Whether a review asked about the entry or a Finding names it. */
	found: boolean;
	/** The counts of its questions, in the header. */
	counts?: ReactElement;
	/** The place of the counts while the level loads. */
	loadingCounts?: ReactElement;
	/** The questions and the Findings. The first heading takes the ref. */
	body: (headingRef?: Ref<HTMLHeadingElement>) => ReactElement;
}

export interface LearningEntryLevelProps {
	nested?: boolean;
	/** Where the level sits, from the drawer. */
	path: LevelPath;
	/**
	 * Absent for an address that names nothing in this workspace. The level shows it only for a read
	 * that succeeded: an entry of an earlier read is not shown while a read runs or after one failed.
	 */
	entry?: LearningEntryView;
	/**
	 * The text of the entry as Learning shows it, or the link to where a resource is. An outcome can
	 * have none.
	 */
	page?: ReactNode;
	/** The mark of a competency in its own color, for the header. Another entry has the icon of its sort. */
	mark?: ReactElement;
	/** The list of the learning outcomes of a competency, if it has any. */
	outcomes?: ReactElement;
	evidence?: EntryEvidenceParts;
	/** The link that opens another entry in this drawer, without its text. */
	entryLink: (key: string) => ReactElement;
	state: LoadState;
}

function EntryList({
	entries,
	entryLink,
	...props
}: {
	entries: readonly EntryRef[];
	"aria-label": string;
} & Pick<LearningEntryLevelProps, "entryLink">) {
	return (
		<ItemGroup variant="outline" render={<ul {...props} />}>
			{entries.map((ref) => {
				const Icon = entryIcon(ref);
				return (
					<li key={ref.key}>
						<Item render={entryLink(ref.key)} variant="row" size="sm">
							<ItemMedia variant="icon">
								<Icon aria-hidden />
							</ItemMedia>
							<ItemContent>
								<ItemTitle>{ref.name}</ItemTitle>
							</ItemContent>
							<ItemActions>
								<span className="text-xs text-muted-foreground">{entryLabel(ref)}</span>
							</ItemActions>
						</Item>
					</li>
				);
			})}
		</ItemGroup>
	);
}

/** What the entry helps with. In the body, so that many links scroll and leave the header short. */
function HelpsWith({
	entry: { kind, helpsWith },
	entryLink,
}: { entry: LearningEntryView } & Pick<LearningEntryLevelProps, "entryLink">) {
	return (
		<p className="flex flex-wrap items-center gap-x-2 gap-y-1 text-sm">
			<span className="text-muted-foreground">{kind === "OUTCOME" ? "Part of" : "Helps with"}</span>
			{helpsWith.map((ref, index) => (
				<span key={ref.key}>
					<InlineLink render={entryLink(ref.key)} tone="prose">
						{ref.name}
					</InlineLink>
					{index < helpsWith.length - 1 && ","}
				</span>
			))}
		</p>
	);
}

interface BodyProps extends Pick<
	LearningEntryLevelProps,
	"page" | "entryLink" | "outcomes" | "evidence"
> {
	entry: LearningEntryView;
	/** The first heading of the body, as a place for focus after a failed read loads. */
	headingRef: Ref<HTMLHeadingElement>;
}

function OutcomeBody({
	entry: { helpedBy },
	page,
	entryLink,
	outcomes,
	evidence,
	headingRef,
}: BodyProps) {
	return (
		<>
			{outcomes !== undefined && (
				<Section title="Learning outcomes" headingRef={headingRef}>
					{outcomes}
				</Section>
			)}
			{evidence?.body(outcomes === undefined ? headingRef : undefined)}
			<Section title="Try this">
				{helpedBy.length === 0 ? (
					<p className="text-sm text-muted-foreground">No activities or resources yet.</p>
				) : (
					<EntryList aria-label="Try this" entries={helpedBy} entryLink={entryLink} />
				)}
			</Section>
			{page !== undefined && <Section title="About">{page}</Section>}
		</>
	);
}

function ActivityBody({
	entry: { doneWhen, helpedBy },
	page,
	entryLink,
	evidence,
	headingRef,
}: BodyProps) {
	return (
		<>
			{page !== undefined && (
				<Section title="What to do" headingRef={headingRef}>
					{page}
				</Section>
			)}
			{doneWhen !== null && (
				<Section title="Done when" headingRef={page === undefined ? headingRef : undefined}>
					<p className="max-w-2xl text-sm">{doneWhen}</p>
				</Section>
			)}
			{helpedBy.length > 0 && (
				<Section title="What helps">
					<EntryList aria-label="What helps" entries={helpedBy} entryLink={entryLink} />
				</Section>
			)}
			{/* Reviews mostly ask nothing about an activity. Then nothing is missing. */}
			{evidence?.found === true && evidence.body()}
		</>
	);
}

function ResourceBody({ page, evidence, headingRef }: BodyProps) {
	const asked = evidence?.found === true;
	return (
		<>
			{asked && evidence.body(headingRef)}
			{page !== undefined && (
				<Section title="About" headingRef={asked ? undefined : headingRef}>
					{page}
				</Section>
			)}
		</>
	);
}

const BODIES: Record<string, (props: BodyProps) => ReactElement> = {
	OUTCOME: OutcomeBody,
	ACTIVITY: ActivityBody,
	RESOURCE: ResourceBody,
};

/**
 * One outcome, activity or resource of Learning, with what Reviews say about it. An outcome starts
 * with its questions, its Checks and its Findings, and then offers what to try. An activity starts
 * with what to do. The level collects and adds nothing up: only a question has a status, and no mark
 * says that somebody reached an outcome.
 */
export function LearningEntryLevel({
	nested,
	path,
	entry: lastRead,
	page,
	entryLink,
	mark,
	outcomes,
	evidence,
	state,
}: LearningEntryLevelProps) {
	const firstHeading = useRef<HTMLHeadingElement>(null);
	const retryRef = useFocusOnLeave(firstHeading);
	const loading = state.status === "loading";
	// A failure can be a refusal, and a read that runs can be for another workspace. So the name, the
	// summary and the counts of an earlier read show only beside a read that succeeded.
	const entry = state.status === "ready" ? lastRead : undefined;
	const Icon = entry && entryIcon(entry);

	let body: ReactNode;
	if (loading) {
		body = (
			<LoadingRegion label="Loading this page">
				<div className="flex flex-col gap-3">
					<Skeleton className="h-6 w-32" />
					<Skeleton className="h-11 w-full" />
					<Skeleton className="h-11 w-full" />
					<Skeleton className="h-11 w-full" />
				</div>
			</LoadingRegion>
		);
	} else if (state.status === "error") {
		body = <QueryErrorAlert {...state} title="We could not load this page" retryRef={retryRef} />;
	} else if (entry === undefined) {
		body = (
			<EmptyState
				title="We could not find this"
				description="Check the link, or ask a workspace admin whether it is still in this workspace."
			/>
		);
	} else {
		const Body = BODIES[entry.kind] ?? ResourceBody;
		body = (
			<>
				{entry.helpsWith.length > 0 && <HelpsWith entry={entry} entryLink={entryLink} />}
				<Body
					entry={entry}
					page={page}
					entryLink={entryLink}
					outcomes={outcomes}
					evidence={evidence}
					headingRef={firstHeading}
				/>
			</>
		);
	}

	return (
		<>
			<LevelHeader
				nested={nested}
				path={path}
				current={entry === undefined ? "Learning" : entryLabel(entry)}
				loading={loading}
				title={entry?.name}
				mark={
					Icon && (mark ?? <Icon aria-hidden className="size-6 shrink-0 text-muted-foreground" />)
				}
				chips={
					entry !== undefined &&
					(entry.archived || entry.minutes !== null) && (
						<span className="flex flex-wrap gap-x-4 gap-y-1 text-sm text-muted-foreground">
							{entry.minutes !== null && (
								<span className="inline-flex items-center gap-1.5">
									<ClockIcon aria-hidden className="size-3.5 shrink-0" />
									About {countOf(entry.minutes, "minute", "minutes")}
								</span>
							)}
							{entry.archived && (
								<span className="inline-flex items-center gap-1.5">
									<ArchiveIcon aria-hidden className="size-3.5 shrink-0" />A workspace admin
									archived this.
								</span>
							)}
						</span>
					)
				}
				aside={loading ? evidence?.loadingCounts : entry && evidence?.counts}
			/>
			<DrawerBody className="flex flex-col gap-6 pt-2">
				{/* A summary has no limit of length. Here it scrolls, and the header stays short on a phone. */}
				{entry !== undefined && entry.summary !== "" && (
					<p className="text-sm text-muted-foreground">{entry.summary}</p>
				)}
				<Separator />
				{body}
			</DrawerBody>
		</>
	);
}
