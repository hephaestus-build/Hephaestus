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
import { type ComponentProps, type ReactElement, type RefObject, useRef, useState } from "react";

import { cn } from "cn";

import { Section } from "@/components/patterns/page/Section";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import {
	Command,
	CommandEmpty,
	CommandGroup,
	CommandInput,
	CommandItem,
	CommandItemIcon,
	CommandItemText,
	CommandList,
} from "@/components/ui/command";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuGroup,
	DropdownMenuItem,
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
import { Popover, PopoverContent, PopoverTitle, PopoverTrigger } from "@/components/ui/popover";
import { Skeleton } from "@/components/ui/skeleton";
import { getGroupVisual, groupInk } from "@/domain/learning/group-visuals";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import type { LoadState } from "@/lib/panel-state";
import { andList } from "@/lib/text";

import { entryIcon, type EntryRef } from "@/domain/learning/learning-entry";
import { countQuestionStatuses, type OwnQuestion } from "@/domain/learning/question-status";
import { QuestionStatusCountList } from "@/domain/learning/QuestionStatusCountList";

/** A competency or a learning outcome, as a row of the section names it. */
export interface FocusOutcome {
	key: string;
	type: "COMPETENCY" | "LEARNING_OUTCOME";
	name: string;
	/** Only a competency has them. */
	icon: string | null;
	color: string | null;
	/** The competencies of a learning outcome, by name. Empty for one that is no longer in use. */
	partOf: readonly string[];
}

/** A competency that the reader can choose, with its learning outcomes. */
export interface FocusChoice {
	key: string;
	name: string;
	icon: string | null;
	color: string | null;
	/** It is in focus already, so it cannot be chosen again. */
	inFocus: boolean;
	outcomes: readonly { key: string; name: string; inFocus: boolean }[];
}

/**
 * One thing that the reader chose to work on: a competency or a learning outcome, a goal in their
 * own words, or an outcome with such a goal.
 */
export type FocusItem = {
	id: string;
	/** Hephaestus can write a goal after the reader agreed in a conversation. */
	startedBy: "PERSON" | "HEPHAESTUS";
} & (
	| {
			outcome: FocusOutcome;
			/** The goal for this outcome, if the reader set one. */
			words?: string;
	  }
	| { outcome?: undefined; words: string }
);

export interface InFocusProps {
	/** What is in focus now, in the order in which the reader added it. */
	items: readonly FocusItem[];
	/** Every competency of the workspace in its order, each with its learning outcomes. */
	choices: readonly FocusChoice[];
	/** The link that opens an outcome, an activity or a resource, without its text. */
	entryLink: (key: string) => ReactElement;
	/** The link to every goal, also one that is reached or no longer in use, without its text. */
	goalsLink: ReactElement;
	/**
	 * The questions of each outcome by its key, from the read of all competencies. Development
	 * areas counts from the same read, so the two sections cannot show different counts. Absent while
	 * that read loads or after it failed: a row then shows no counts, and the goals stay in use.
	 */
	questions?: ReadonlyMap<string, readonly OwnQuestion[]>;
	/** One activity or resource to try next for an outcome, by the key of the outcome. */
	tryNext?: ReadonlyMap<string, EntryRef>;
	/** The change in flight: a new entry, or a change to the item with this ID. No other change starts. */
	pending?: "adding" | { id: string };
	onChoose: (outcomeKey: string) => void;
	/** Opens the form for the goal of an item. Without an item, for a new goal without an outcome. */
	onWriteGoal: (item?: FocusItem) => void;
	onReached: (item: FocusItem) => void;
	onRemove: (item: FocusItem) => void;
	state: LoadState;
}

const canChoose = (choices: readonly FocusChoice[]) =>
	choices.some(({ inFocus, outcomes }) => !inFocus || outcomes.some((outcome) => !outcome.inFocus));

const OutcomeIcon = entryIcon({ kind: "OUTCOME", type: "LEARNING_OUTCOME" });

function ChoiceItem({
	name,
	inFocus,
	icon,
	...props
}: {
	name: string;
	inFocus: boolean;
	icon: ReactElement;
} & Pick<ComponentProps<typeof CommandItem>, "value" | "keywords" | "className" | "onSelect">) {
	return (
		<CommandItem
			disabled={inFocus}
			data-agent-confirm={`Adds ${name} to what you have in focus.`}
			{...props}
		>
			<CommandItemIcon>{icon}</CommandItemIcon>
			<CommandItemText className="whitespace-normal">{name}</CommandItemText>
			{inFocus && <span className="shrink-0 text-xs text-muted-foreground">In focus</span>}
		</CommandItem>
	);
}

/** Each competency with its learning outcomes under it, and a search over both. */
function Choices({ choices, onChoose }: Pick<InFocusProps, "choices" | "onChoose">) {
	return (
		<Command filter="contains">
			<CommandInput
				aria-label="Search competencies and learning outcomes"
				placeholder="Search competencies and outcomes…"
			/>
			<CommandEmpty>Nothing matches your search.</CommandEmpty>
			<CommandList>
				{choices.map((competency) => {
					const { Icon, pill } = getGroupVisual(competency.icon, competency.color);
					return (
						<CommandGroup key={competency.key} aria-label={competency.name}>
							<ChoiceItem
								value={competency.key}
								name={competency.name}
								inFocus={competency.inFocus}
								icon={<Icon aria-hidden className={cn("size-4", groupInk(pill))} />}
								onSelect={() => onChoose(competency.key)}
							/>
							{competency.outcomes.map((outcome) => (
								<ChoiceItem
									key={outcome.key}
									// A learning outcome can stand under two competencies.
									value={JSON.stringify([competency.key, outcome.key])}
									name={outcome.name}
									// The name of a competency also finds what belongs to it.
									keywords={[competency.name]}
									inFocus={outcome.inFocus}
									icon={<OutcomeIcon aria-hidden className="size-4" />}
									className="ms-6"
									onSelect={() => onChoose(outcome.key)}
								/>
							))}
						</CommandGroup>
					);
				})}
			</CommandList>
		</Command>
	);
}

function AddToFocus({
	choices,
	pending,
	onChoose,
	onWriteGoal,
}: Pick<InFocusProps, "choices" | "pending" | "onChoose" | "onWriteGoal">) {
	const [open, setOpen] = useState(false);
	const busy = {
		pending: pending === "adding",
		disabled: pending !== undefined,
		focusableWhenDisabled: true,
	};
	if (!canChoose(choices)) {
		return (
			<Button variant="outline" size="sm" {...busy} onClick={() => onWriteGoal()}>
				<PlusIcon data-icon="inline-start" aria-hidden />
				Add a goal
			</Button>
		);
	}
	return (
		<Popover open={open} onOpenChange={setOpen}>
			{/* The trigger opens by its own `disabled`, not by that of its button. */}
			<PopoverTrigger
				disabled={busy.disabled}
				focusableWhenDisabled
				render={<Button variant="outline" size="sm" {...busy} />}
			>
				<PlusIcon data-icon="inline-start" aria-hidden />
				Add to focus
			</PopoverTrigger>
			<PopoverContent align="end" className="w-96 gap-0 p-0">
				<PopoverTitle className="sr-only">Add to focus</PopoverTitle>
				<Choices
					choices={choices}
					onChoose={(key) => {
						setOpen(false);
						onChoose(key);
					}}
				/>
				{/* Outside the list, so that a search never hides it. */}
				<div className="border-t p-1.5">
					<Button
						variant="ghost"
						size="sm"
						className="w-full justify-start"
						onClick={() => {
							setOpen(false);
							onWriteGoal();
						}}
					>
						<PencilLineIcon data-icon="inline-start" aria-hidden />
						Write a goal in your own words
					</Button>
				</div>
			</PopoverContent>
		</Popover>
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
						aria-label={`Actions for ${item.outcome === undefined ? item.words : item.outcome.name}`}
					/>
				}
			>
				<MoreHorizontalIcon aria-hidden />
			</DropdownMenuTrigger>
			<DropdownMenuContent align="end">
				<DropdownMenuGroup>
					{/* The row of a competency offers this in its line. A learning outcome already says what. */}
					{item.outcome?.type === "LEARNING_OUTCOME" && item.words === undefined && (
						<DropdownMenuItem onSelect={() => onWriteGoal(item)}>
							<PencilLineIcon aria-hidden />
							Add a goal in your own words
						</DropdownMenuItem>
					)}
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
	entryLink,
	questions,
	tryNext,
	pending,
	onWriteGoal,
	onReached,
	onRemove,
}: { item: FocusItem; heading: RefObject<HTMLElement | null> } & Pick<
	InFocusProps,
	"entryLink" | "questions" | "tryNext" | "pending" | "onWriteGoal" | "onReached" | "onRemove"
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
	if (item.outcome === undefined) {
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
	const { key, type, name, icon, color, partOf } = item.outcome;
	const isCompetency = type === "COMPETENCY";
	const { Icon, pill } = getGroupVisual(icon, color);
	const asked = questions?.get(key) ?? [];
	const next = tryNext?.get(key);
	return (
		<Item ref={leaveRef} render={<li />} variant="row">
			<ItemMedia variant="icon">
				{isCompetency ? (
					<Icon aria-hidden className={groupInk(pill)} />
				) : (
					<OutcomeIcon aria-hidden />
				)}
			</ItemMedia>
			<ItemContent className="basis-56">
				<ItemTitle>
					<InlineLink render={entryLink(key)} tone="inherit">
						{name}
					</InlineLink>
				</ItemTitle>
				{!isCompetency && (
					<ItemDescription>
						{partOf.length === 0
							? "Learning outcome"
							: `Learning outcome of ${andList.format(partOf)}`}
					</ItemDescription>
				)}
				{item.words !== undefined && (
					<ItemDescription className="wrap-anywhere text-foreground">
						{item.words}
						{written && (
							<span className="block text-muted-foreground">{STARTED_BY_HEPHAESTUS}</span>
						)}
					</ItemDescription>
				)}
				{item.words === undefined && isCompetency && (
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
				)}
				{next !== undefined && (
					<ItemDescription>
						Try this:{" "}
						<InlineLink render={entryLink(next.key)} tone="prose">
							{next.name}
						</InlineLink>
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
 * The second section of the Profile: the competencies and learning outcomes that the reader chose to
 * work on, each with their goal in their own words if they set one, and the goals that name neither.
 */
export function InFocus({
	items,
	choices,
	entryLink,
	goalsLink,
	questions,
	tryNext,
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
			description="What you chose to work on. Hephaestus keeps your goals in mind when it talks with you. A goal that names no competency or outcome goes with you to each workspace."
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
							canChoose(choices)
								? "Choose a competency or a learning outcome that you want to get better at, or write a goal in your own words."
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
								entryLink={entryLink}
								questions={questions}
								tryNext={tryNext}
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
