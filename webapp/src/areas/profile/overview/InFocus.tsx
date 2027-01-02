import {
	ArrowRightIcon,
	CircleCheckIcon,
	CircleMinusIcon,
	MoreHorizontalIcon,
	PencilIcon,
	PencilLineIcon,
	PlusIcon,
	TargetIcon,
} from "lucide-react";
import { type ReactElement, type RefObject, useRef } from "react";

import { Section } from "@/components/patterns/page/Section";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuGroup,
	DropdownMenuItem,
	DropdownMenuLabel,
	DropdownMenuSeparator,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemMedia,
	ItemTitle,
} from "@/components/ui/item";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { getGroupVisual, groupInk } from "@/domain/learning/group-visuals";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import type { LoadState } from "@/lib/panel-state";

import { countQuestionStatuses, type OwnQuestion } from "@/domain/learning/question-status";
import { QuestionStatusCountList } from "@/domain/learning/QuestionStatusCountList";

/** A competency as a row of the section names it. */
export interface FocusCompetency {
	key: string;
	name: string;
	icon: string | null;
	color: string | null;
}

/**
 * One thing that the reader chose to work on: a competency, a goal in their own words, or a
 * competency with such a goal.
 */
export type FocusItem = {
	id: string;
	/** Hephaestus can write a goal after the reader agreed in a conversation. */
	startedBy: "PERSON" | "HEPHAESTUS";
} & (
	| {
			competency: FocusCompetency;
			/** The goal for this competency, if the reader set one. */
			words?: string;
	  }
	| { competency?: undefined; words: string }
);

export interface InFocusProps {
	/** What is in focus now, in the order in which the reader added it. */
	items: readonly FocusItem[];
	/** The competencies that the reader can still add, in the order of the workspace. */
	choices: readonly FocusCompetency[];
	/** The link that opens a competency, without its text. */
	competencyLink: (key: string) => ReactElement;
	/** The link to every goal, also one that is reached or no longer in use, without its text. */
	goalsLink: ReactElement;
	/**
	 * The questions of each competency by its key, from the read of all competencies. Development
	 * areas counts from the same read, so the two sections cannot show different counts. Absent while
	 * that read loads or after it failed: a row then shows no counts, and the goals stay in use.
	 */
	questions?: ReadonlyMap<string, readonly OwnQuestion[]>;
	/** The change in flight: a new entry, or a change to the item with this ID. No other change starts. */
	pending?: "adding" | { id: string };
	onChoose: (competencyKey: string) => void;
	/** Opens the form for the goal of an item. Without an item, for a new goal without a competency. */
	onWriteGoal: (item?: FocusItem) => void;
	onReached: (item: FocusItem) => void;
	onRemove: (item: FocusItem) => void;
	state: LoadState;
}

function AddToFocus({
	choices,
	pending,
	onChoose,
	onWriteGoal,
}: Pick<InFocusProps, "choices" | "pending" | "onChoose" | "onWriteGoal">) {
	return (
		<DropdownMenu>
			{/* The trigger opens on an arrow key by its own `disabled`, not by that of its button. */}
			<DropdownMenuTrigger
				disabled={pending !== undefined}
				focusableWhenDisabled
				render={
					<Button
						variant="outline"
						size="sm"
						pending={pending === "adding"}
						disabled={pending !== undefined}
						focusableWhenDisabled
					/>
				}
			>
				<PlusIcon data-icon="inline-start" aria-hidden />
				Add to focus
			</DropdownMenuTrigger>
			<DropdownMenuContent align="end">
				{choices.length > 0 && (
					<>
						<DropdownMenuGroup>
							<DropdownMenuLabel>A competency</DropdownMenuLabel>
							{choices.map(({ key, name, icon, color }) => {
								const { Icon, pill } = getGroupVisual(icon, color);
								return (
									<DropdownMenuItem
										key={key}
										onSelect={() => onChoose(key)}
										data-agent-confirm={`Adds ${name} to what you have in focus.`}
									>
										<Icon aria-hidden className={groupInk(pill)} />
										{name}
									</DropdownMenuItem>
								);
							})}
						</DropdownMenuGroup>
						<DropdownMenuSeparator />
					</>
				)}
				<DropdownMenuGroup>
					<DropdownMenuItem onSelect={() => onWriteGoal()}>
						<PencilLineIcon aria-hidden />A goal in your own words
					</DropdownMenuItem>
				</DropdownMenuGroup>
			</DropdownMenuContent>
		</DropdownMenu>
	);
}

function ItemMenu({
	item,
	pending,
	disabled,
	onWriteGoal,
	onReached,
	onRemove,
}: { item: FocusItem; pending: boolean; disabled: boolean } & Pick<
	InFocusProps,
	"onWriteGoal" | "onReached" | "onRemove"
>) {
	return (
		<DropdownMenu>
			<DropdownMenuTrigger
				disabled={disabled}
				focusableWhenDisabled
				render={
					<Button
						variant="ghost"
						size="icon-sm"
						pending={pending}
						disabled={disabled}
						focusableWhenDisabled
						aria-label={`Actions for ${item.competency === undefined ? item.words : item.competency.name}`}
					/>
				}
			>
				<MoreHorizontalIcon aria-hidden />
			</DropdownMenuTrigger>
			<DropdownMenuContent align="end">
				<DropdownMenuGroup>
					{item.words !== undefined && (
						<>
							<DropdownMenuItem onSelect={() => onWriteGoal(item)}>
								<PencilIcon aria-hidden />
								Edit goal
							</DropdownMenuItem>
							<DropdownMenuItem
								onSelect={() => onReached(item)}
								data-agent-confirm="Marks this goal as reached and takes it out of focus."
							>
								<CircleCheckIcon aria-hidden />
								Mark goal as reached
							</DropdownMenuItem>
						</>
					)}
					<DropdownMenuItem
						onSelect={() => onRemove(item)}
						data-agent-confirm="Takes this out of what you have in focus."
					>
						<CircleMinusIcon aria-hidden />
						Remove from focus
					</DropdownMenuItem>
				</DropdownMenuGroup>
			</DropdownMenuContent>
		</DropdownMenu>
	);
}

// The reader can replace every word later, so the line says who started the goal, not who wrote it.
const STARTED_BY_HEPHAESTUS = "Hephaestus started this goal after you agreed.";

function FocusRow({
	item,
	heading,
	competencyLink,
	questions,
	pending,
	onWriteGoal,
	onReached,
	onRemove,
}: { item: FocusItem; heading: RefObject<HTMLElement | null> } & Pick<
	InFocusProps,
	"competencyLink" | "questions" | "pending" | "onWriteGoal" | "onReached" | "onRemove"
>) {
	// A goal that is reached or removed leaves the list with the button that had focus.
	const leaveRef = useFocusOnLeave(heading);
	const menu = (
		<ItemActions>
			<ItemMenu
				item={item}
				pending={typeof pending === "object" && pending.id === item.id}
				disabled={pending !== undefined}
				onWriteGoal={onWriteGoal}
				onReached={onReached}
				onRemove={onRemove}
			/>
		</ItemActions>
	);
	const written = item.startedBy === "HEPHAESTUS" && item.words !== undefined;
	if (item.competency === undefined) {
		return (
			<Item ref={leaveRef} render={<li />} variant="row">
				<ItemMedia variant="icon">
					<TargetIcon aria-hidden />
				</ItemMedia>
				<ItemContent>
					<ItemTitle className="wrap-anywhere">{item.words}</ItemTitle>
					{written && <ItemDescription>{STARTED_BY_HEPHAESTUS}</ItemDescription>}
				</ItemContent>
				{menu}
			</Item>
		);
	}
	const { key, name, icon, color } = item.competency;
	const { Icon, pill } = getGroupVisual(icon, color);
	const asked = questions?.get(key) ?? [];
	return (
		<Item ref={leaveRef} render={<li />} variant="row">
			<ItemMedia variant="icon">
				<Icon aria-hidden className={groupInk(pill)} />
			</ItemMedia>
			<ItemContent className="basis-56">
				<ItemTitle>
					<InlineLink render={competencyLink(key)} tone="inherit">
						{name}
					</InlineLink>
				</ItemTitle>
				{item.words === undefined ? (
					<ItemDescription>
						No goal yet.{" "}
						<Button
							variant="link"
							size="inline"
							disabled={pending !== undefined}
							aria-label={`Add a goal for ${name}`}
							onClick={() => onWriteGoal(item)}
						>
							Add a goal
						</Button>
					</ItemDescription>
				) : (
					<ItemDescription className="wrap-anywhere text-foreground">
						{item.words}
						{written && (
							<span className="block text-muted-foreground">{STARTED_BY_HEPHAESTUS}</span>
						)}
					</ItemDescription>
				)}
			</ItemContent>
			{asked.length > 0 && (
				<QuestionStatusCountList
					counts={countQuestionStatuses(asked)}
					size="sm"
					aria-label={`Questions of ${name} by status`}
					className="max-sm:order-last max-sm:basis-full max-sm:ps-7"
				/>
			)}
			{menu}
		</Item>
	);
}

/**
 * The second section of the Profile: the competencies that the reader chose to work on, each with
 * their goal in their own words if they set one, and the goals that name no competency.
 */
export function InFocus({
	items,
	choices,
	competencyLink,
	goalsLink,
	questions,
	pending,
	onChoose,
	onWriteGoal,
	onReached,
	onRemove,
	state,
}: InFocusProps) {
	const heading = useRef<HTMLHeadingElement>(null);
	const retryRef = useFocusOnLeave(heading);
	// The first entry replaces the empty state, with the button that had focus.
	const emptyRef = useFocusOnLeave(heading);
	const add = (
		<AddToFocus choices={choices} pending={pending} onChoose={onChoose} onWriteGoal={onWriteGoal} />
	);
	const ready = state.status === "ready";
	// The reader finds a goal that is reached or no longer in use there, also with nothing in focus.
	const allGoals = (
		<p>
			<InlineLink render={goalsLink} tone="action" size="sm">
				All goals and preferences
				<ArrowRightIcon className="size-3.5 shrink-0" aria-hidden />
			</InlineLink>
		</p>
	);
	return (
		<Section
			size="lg"
			title="In focus"
			headingRef={heading}
			description="What you chose to work on. Hephaestus keeps your goals in mind when it talks with you. A goal without a competency goes with you to each workspace."
			// While nothing is in focus, the empty state holds the button.
			actions={ready && items.length > 0 ? add : undefined}
		>
			{state.status === "error" && (
				<QueryErrorAlert
					{...state}
					title="We could not load what you have in focus"
					retrySubject="what you have in focus"
					retryRef={retryRef}
					className="max-w-xl"
				/>
			)}
			{state.status === "loading" && (
				<LoadingRegion label="Loading what you have in focus">
					<ItemGroup variant="outline">
						{["first", "second"].map((row) => (
							<Item key={row} variant="row">
								<Skeleton className="size-4 rounded-sm" />
								<ItemContent className="gap-1.5">
									<Skeleton className="h-4 w-44" />
									<Skeleton className="h-4 w-72 max-w-full" />
								</ItemContent>
							</Item>
						))}
					</ItemGroup>
				</LoadingRegion>
			)}
			{ready && items.length === 0 && (
				<div ref={emptyRef} className="flex flex-col gap-3">
					<EmptyState
						icon={<TargetIcon />}
						title="Nothing in focus"
						description={
							choices.length > 0
								? "Choose a competency that you want to get better at, or write a goal in your own words."
								: "Write a goal in your own words."
						}
						action={add}
					/>
					{allGoals}
				</div>
			)}
			{ready && items.length > 0 && (
				<div className="flex flex-col gap-3">
					<ItemGroup variant="outline" render={<ul aria-label="In focus" />}>
						{items.map((item) => (
							<FocusRow
								key={item.id}
								item={item}
								heading={heading}
								competencyLink={competencyLink}
								questions={questions}
								pending={pending}
								onWriteGoal={onWriteGoal}
								onReached={onReached}
								onRemove={onRemove}
							/>
						))}
					</ItemGroup>
					{allGoals}
				</div>
			)}
		</Section>
	);
}
