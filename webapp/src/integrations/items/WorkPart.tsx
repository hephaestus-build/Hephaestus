import { partLabel, type Part } from "./relations";

/** Name a location beside its work. A live page is not a link to a captured version. */
export function WorkPart({ part }: { part: Part }) {
	return <bdi className="wrap-anywhere">{partLabel(part)}</bdi>;
}
