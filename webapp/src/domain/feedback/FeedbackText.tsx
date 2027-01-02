import { Fragment } from "react";

import { ItemReference, ItemScope, isNumbered } from "@/domain/items/ItemReference";

import type { FeedbackTextSegment } from "@/domain/feedback/feedback-text";

export interface FeedbackTextProps {
	segments: FeedbackTextSegment[];
	/** A paragraph when the text stands on its own, a span when it sits inside other text. */
	as?: "p" | "span";
	className?: string;
}

/** Punctuation that must stay on the line of the work link before it. */
const LEADING_PUNCTUATION = /^[.,;:!?)]+/u;

/** The punctuation a text segment opens with when a work link comes right before it. */
function punctuationAfterWork(segments: FeedbackTextSegment[], index: number): string | undefined {
	const [segment, next] = [segments[index], segments[index + 1]];
	return segment?.type === "work" && next?.type === "text"
		? LEADING_PUNCTUATION.exec(next.text)?.[0]
		: undefined;
}

export function FeedbackText({ segments, as: Component = "span", className }: FeedbackTextProps) {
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
					const node = <Segment segment={segment} />;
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

function Segment({ segment }: { segment: FeedbackTextSegment }) {
	if (segment.type === "text") {
		return segment.text;
	}
	const to = segment.ref.reference;
	return isNumbered(to) ? (
		<ItemReference to={to} level="number" />
	) : (
		<ItemReference to={to} level="short" />
	);
}
