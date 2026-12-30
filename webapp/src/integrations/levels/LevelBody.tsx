import type { ComponentProps, ReactElement, ReactNode } from "react";

import { cn } from "cn";
import { LineTabCount } from "@/components/patterns/details/LineTabsRail";
import { Section } from "@/components/patterns/page/Section";
import { DrawerBody } from "@/components/ui/drawer";

/**
 * The body of a level under its header: its blocks, 24 px apart. Not a flex column: in one, a block
 * that hides its overflow shrinks to nothing when the level is taller than the window.
 */
export function LevelBody({ className, ...props }: ComponentProps<typeof DrawerBody>) {
	return <DrawerBody className={cn("pt-2 [&>*+*]:mt-6", className)} {...props} />;
}

export interface LevelBlockProps {
	/** Names the block. A block without a title is the first thing of the level, such as its picture. */
	title?: string;
	/** How many things the block holds, beside its title. */
	count?: number;
	/** One control for the whole block, at the end of the title line. */
	action?: ReactElement;
	children: ReactNode;
}

/** A block of the level with its title. The first screen of a level holds at most three. */
export function LevelBlock({ title, count, action, children }: LevelBlockProps) {
	if (title === undefined) {
		return <div data-slot="level-block">{children}</div>;
	}
	return (
		<Section
			data-slot="level-block"
			// One level under the title of the level.
			level={3}
			size="sm"
			title={
				<>
					{title}
					<LineTabCount count={count} />
				</>
			}
			actions={action}
		>
			{children}
		</Section>
	);
}
