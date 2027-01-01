import type { Readers } from "#src/mentoring/sessions/together/forms.ts";

// Two circles that a tool or a workspace defines. Only the same circle is known here.
const same = (circle: Readers, of: Readers) => {
	if ("workspace" in circle && "workspace" in of) {
		// Work of one workspace never goes to another. Members cannot open what is for admins.
		return circle.workspace === of.workspace && (circle.admins === true || of.admins !== true)
			? "yes"
			: "no";
	}
	const equal =
		("item" in circle && "item" in of && circle.item === of.item) ||
		("place" in circle && "place" in of && circle.place === of.place);
	return equal ? "yes" : "ask";
};

// May every reader of `circle` open what `of` allows? The one place that decides it.
// "ask" means that only the tool or the membership knows: Java answers it fresh, and not known is no.
export function opens(circle: Readers, of: Readers): "yes" | "no" | "ask" {
	if ("people" in of) {
		// A circle that a tool or a workspace defines can hold anybody.
		return "people" in circle && circle.people.every((person) => of.people.includes(person))
			? "yes"
			: "no";
	}
	return "people" in circle ? "ask" : same(circle, of);
}
