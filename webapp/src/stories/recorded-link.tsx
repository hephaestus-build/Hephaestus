import { fn } from "storybook/test";

import { InlineLink } from "@/components/ui/inline-link";

/** Records the target of each link that a story pressed. Clear it at the start of a play function. */
export const opened = fn();

/** A link for a `…Link` render prop of a part: a press records `target` instead of leaving the story. */
export const recordedLink = (target: string) => (
	<InlineLink
		tone="inherit"
		onClick={() => {
			opened(target);
		}}
	/>
);
