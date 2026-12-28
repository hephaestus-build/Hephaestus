import { flushSync } from "react-dom";

export interface FormError {
	/** The `id` of the control this is about, or of a group that can take focus. */
	fieldId: string;
	message: string;
	/** Shows a field that is not in the document yet, such as one in a collapsed section. */
	reveal?: () => void;
}

/** Moves the reader to the field, with its label in view. */
export function focusFormError({ fieldId, reveal }: FormError) {
	if (reveal) {
		flushSync(reveal);
	}
	// The browser focuses the target of a fragment. `replace` adds no history entry, so Back still
	// leaves the form.
	window.location.replace(`#${fieldId}`);
	// The browser scrolls to the control, which leaves the label above it out of sight.
	document
		.getElementById(fieldId)
		?.closest("[data-slot=field]")
		?.scrollIntoView({ block: "nearest" });
}
