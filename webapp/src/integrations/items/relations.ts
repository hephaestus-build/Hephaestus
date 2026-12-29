import type { EvidenceCitation, ProblemBaselineState } from "@/api/types.gen";
import type { VisibleRef } from "./ladder";

type Work = VisibleRef;

export type Location =
	| {
			type: "file";
			citation: Pick<EvidenceCitation, "path" | "startLine" | "endLine" | "side" | "commit">;
	  }
	| { type: "section"; heading: string; paragraph?: number }
	| { type: "message"; position: number }
	| { type: "card"; section: string; name: string };

export interface Part {
	work: Work;
	location: Location;
}

export function partLabel({ location }: Part) {
	switch (location.type) {
		case "file": {
			const { path, startLine, endLine, side, commit } = location.citation;
			let line;
			if (startLine !== null) {
				line =
					endLine === null || endLine === startLine
						? `Line ${startLine}`
						: `Lines ${startLine}–${endLine}`;
			}
			const sides = new Map([
				["OLD", "Before the change"],
				["NEW", "After the change"],
			]);
			const version = side === null ? undefined : sides.get(side);
			return [path, line, version, commit].filter(Boolean).join(" · ") || "Location unavailable";
		}
		case "section": {
			return location.paragraph === undefined
				? location.heading
				: `${location.heading} · Paragraph ${location.paragraph}`;
		}
		case "message": {
			return `Message ${location.position}`;
		}
		case "card": {
			return `${location.section} · ${location.name}`;
		}
	}
}

export type Relation =
	| { type: "closes" | "led-to" | "discusses"; from: Work; to: Work }
	| { type: "review"; from: Work; to: Work }
	| { type: "feedback"; from: Work; to: Part; outcome: ProblemBaselineState };

export function relationLabel(relation: Relation) {
	switch (relation.type) {
		case "closes": {
			return "closes";
		}
		case "led-to": {
			return "led to";
		}
		case "discusses": {
			return "discusses";
		}
		case "review": {
			return "is a review of";
		}
		case "feedback": {
			return "has feedback on";
		}
	}
}

/** A matching number or project name cannot establish a parent. */
export function reviewOf(review: Work & { parentId?: string }, target: Work): Relation | undefined {
	if (
		review.kind !== "scm.pull_request_review" ||
		target.kind !== "scm.pull_request" ||
		review.origin.sourceKey !== target.origin.sourceKey ||
		review.parentId !== target.id
	) {
		return;
	}
	return { type: "review", from: review, to: target };
}

export function feedbackOn(
	review: Work & { parentId?: string },
	part: Part,
	outcome: ProblemBaselineState,
): Relation | undefined {
	if (!reviewOf(review, part.work)) {
		return;
	}
	return { type: "feedback", from: review, to: part, outcome };
}
