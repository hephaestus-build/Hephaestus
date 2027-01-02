/**
 * "Review 2 of 3": a review's place among the runs of its work. With the total known, every run of
 * a work reviewed more than once says it, the first too; without it, only a later run does.
 */
export function reviewOrdinalLabel(position: number, total?: number): string | undefined {
	if (total !== undefined && total > 1 && total >= position) {
		return `Review ${position} of ${total}`;
	}
	return position > 1 ? `Review ${position}` : undefined;
}
