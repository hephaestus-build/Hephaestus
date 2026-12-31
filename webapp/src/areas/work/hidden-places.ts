/**
 * The teams or groups that a filter offers. An admin also reads the hidden ones, but their work is
 * in no answer, and neither is that of what they contain.
 */
export function withoutHidden<TPlace extends { id: string; hidden?: boolean }>(
	places: readonly TPlace[],
	parentOf: (place: TPlace) => string | undefined,
): TPlace[] {
	const byId = new Map(places.map((place) => [place.id, place]));
	const isHidden = (place: TPlace): boolean => {
		const parent = byId.get(parentOf(place) ?? "");
		return place.hidden === true || (parent !== undefined && isHidden(parent));
	};
	return places.filter((place) => !isHidden(place));
}
