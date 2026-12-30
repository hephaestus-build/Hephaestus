import type { Decorator } from "@storybook/react-vite";
import { InlineLink } from "@/components/ui/inline-link";
import { parts } from "./parts";

export function caption(name: keyof typeof parts): Decorator {
	const { hint, source } = parts[name];
	return function Example(Story) {
		return (
			<figure className="grid max-w-4xl min-w-0 gap-5">
				<div className="min-w-0">
					<Story />
				</div>
				<figcaption className="flex flex-wrap gap-2 text-sm text-muted-foreground">
					{hint}
					<InlineLink href={source} external tone="prose">
						Figma reference
					</InlineLink>
				</figcaption>
			</figure>
		);
	};
}
