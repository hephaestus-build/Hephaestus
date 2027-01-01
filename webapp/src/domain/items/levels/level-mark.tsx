import { cn } from "cn";
import type { Glyph } from "@/components/patterns/status/status-def";
import { Skeleton } from "@/components/ui/skeleton";
import { formatNumber } from "@/lib/numbers";

/**
 * A glyph as the mark of a level, the size of a person's face and a place's picture, so the name
 * starts at the same distance from the edge on every level.
 */
export function levelMark(Icon: Glyph, ink = "text-muted-foreground") {
	return (
		<span
			aria-hidden
			className={cn("flex size-10 shrink-0 items-center justify-center rounded-md bg-muted", ink)}
		>
			<Icon aria-hidden className="size-5" />
		</span>
	);
}

/** The mark of a level that is on the way. A person's is round. */
export function levelMarkSkeleton(shape: "round" | "square" = "square") {
	return (
		<Skeleton
			aria-hidden
			className={cn("size-10", shape === "round" ? "rounded-full" : "rounded-md")}
		/>
	);
}

/** A whole number with its noun: "1 person", "1,204 people". */
export function counted(value: number, one: string, many: string): string {
	return `${formatNumber(value)} ${value === 1 ? one : many}`;
}
