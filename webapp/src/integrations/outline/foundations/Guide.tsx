import { cn } from "cn";
import type { ReactNode } from "react";
import { InlineLink } from "@/components/ui/inline-link";
import { Surface } from "@/integrations/outline/components/Surface";
import { ReviewFrame } from "@/stories/ReviewFrame";
import { parts, type PartName } from "./parts";
import styles from "./Catalogue.module.css";
import nativeSurface from "@/domain/integrations/NativeSurface.module.css";

export function Guide({
	children,
	readings,
}: {
	children: ReactNode;
	readings?: readonly (readonly [string, string])[];
}) {
	return (
		<div
			data-source="OUTLINE"
			className={cn(styles.guide, nativeSurface.paper, nativeSurface.wrapper)}
		>
			{children}
			{readings && (
				<nav className={styles.links} aria-label="Outline sources">
					{readings.map(([label, href]) => (
						<InlineLink key={label} external href={href} tone="prose">
							{label}
						</InlineLink>
					))}
				</nav>
			)}
		</div>
	);
}
export function Example({
	part,
	label,
	children,
}: {
	part: PartName;
	label: string;
	children: ReactNode;
}) {
	return (
		<ReviewFrame id={parts[part].id} label={label}>
			<Surface register="native">{children}</Surface>
		</ReviewFrame>
	);
}
