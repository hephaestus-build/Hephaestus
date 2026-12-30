import { Fragment } from "react";

import type { GroupRef } from "@/api/types.gen";
import { ItemReference, ItemScope, isNumbered } from "@/integrations/items/ItemReference";

import type { FeedbackTextSegment } from "@/components/practice-vocabulary/feedback-text";
import { getGroupVisual, type GroupMark } from "@/components/practice-vocabulary/group-visuals";
import { GroupName } from "@/components/practice-vocabulary/GroupName";
import { PracticePill, PracticeTextPill } from "@/components/practice-vocabulary/PracticePill";

export interface FeedbackTextProps {
	segments: FeedbackTextSegment[];
	onOpenPractice?: (practiceSlug: string) => void;
	/**
	 * The workspace's groups: where a group segment reads its icon and its colour. A group the
	 * list does not carry falls back to the catalog's default folder and grey.
	 */
	groups?: GroupRef[];
	onOpenGroup?: (groupSlug: string) => void;
	/**
	 * The group every practice in the text belongs to, as a table row about one group knows it: its
	 * practices are then named by the row's own label, the gray pill with the group's icon, instead of
	 * the plain pill of running prose.
	 */
	practiceGroup?: GroupMark;
	/** A paragraph when the text stands on its own, a span when it sits inside other text. */
	as?: "p" | "span";
	className?: string;
}

const NO_GROUPS: GroupRef[] = [];

/** Punctuation that must stay on the line of the work link before it. */
const LEADING_PUNCTUATION = /^[.,;:!?)]+/u;

/** The punctuation a text segment opens with when a work link comes right before it. */
function punctuationAfterWork(segments: FeedbackTextSegment[], index: number): string | undefined {
	const [segment, next] = [segments[index], segments[index + 1]];
	return segment?.type === "work" && next?.type === "text"
		? LEADING_PUNCTUATION.exec(next.text)?.[0]
		: undefined;
}

export function FeedbackText({
	segments,
	onOpenPractice,
	groups,
	onOpenGroup,
	practiceGroup,
	as: Component = "span",
	className,
}: FeedbackTextProps) {
	return (
		<ItemScope
			items={segments.flatMap((segment) =>
				segment.type === "work" ? [segment.ref.reference] : [],
			)}
		>
			<Component className={className}>
				{segments.map((segment, index) => {
					// A link with its icon is an atomic inline, so a line may break after it, even before a
					// full stop. The punctuation that follows it moves into one unbreakable span with it.
					const held = punctuationAfterWork(segments, index - 1);
					if (held !== undefined && segment.type === "text") {
						return <Fragment key={index}>{segment.text.slice(held.length)}</Fragment>;
					}
					const node = (
						<Segment
							segment={segment}
							onOpenPractice={onOpenPractice}
							groups={groups}
							onOpenGroup={onOpenGroup}
							practiceGroup={practiceGroup}
						/>
					);
					const mark = punctuationAfterWork(segments, index);
					return mark === undefined ? (
						<Fragment key={index}>{node}</Fragment>
					) : (
						<span key={index} className="whitespace-nowrap">
							{node}
							{mark}
						</span>
					);
				})}
			</Component>
		</ItemScope>
	);
}

function Segment({
	segment,
	onOpenPractice,
	groups = NO_GROUPS,
	onOpenGroup,
	practiceGroup,
}: {
	segment: FeedbackTextSegment;
} & Pick<FeedbackTextProps, "onOpenPractice" | "groups" | "onOpenGroup" | "practiceGroup">) {
	if (segment.type === "text") {
		return segment.text;
	}
	if (segment.type === "work") {
		const to = segment.ref.reference;
		return isNumbered(to) ? (
			<ItemReference to={to} level="number" />
		) : (
			<ItemReference to={to} level="short" />
		);
	}
	if (segment.type === "group") {
		const group = groups.find((candidate) => candidate.slug === segment.slug);
		const { Icon, pill } = getGroupVisual(group?.icon, group?.color);
		return (
			<GroupName
				name={segment.name}
				icon={Icon}
				pill={pill}
				onOpen={onOpenGroup && (() => onOpenGroup(segment.slug))}
				className="align-baseline"
			/>
		);
	}
	return practiceGroup === undefined ? (
		<PracticeTextPill
			name={segment.name}
			onOpen={onOpenPractice && (() => onOpenPractice(segment.slug))}
			className="align-baseline"
		/>
	) : (
		<PracticePill
			name={segment.name}
			onOpen={onOpenPractice && (() => onOpenPractice(segment.slug))}
			group={practiceGroup}
			// A pill is taller than the line: a little margin keeps pills on wrapped lines apart.
			className="my-0.5 align-middle"
		/>
	);
}
