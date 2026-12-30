import type { Decorator } from "@storybook/react-vite";

/**
 * A container of a fixed width for a part that answers to container queries: the viewport of a
 * story says nothing about the column the part stands in. Each sets its width itself, so it also
 * holds inside a meta decorator that limits the width of the other stories.
 */
export const inNarrowContainer: Decorator = (Story) => (
	<div className="w-80">
		<Story />
	</div>
);

export const inWideContainer: Decorator = (Story) => (
	<div className="w-350">
		<Story />
	</div>
);
