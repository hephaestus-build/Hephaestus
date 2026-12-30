import { CatchBoundary } from "@tanstack/react-router";
import { cn } from "cn";
import { type ReactNode, Suspense, useState } from "react";

import { Skeleton } from "@/components/ui/skeleton";
import { type LazyComponent, useLazyComponent } from "@/lib/lazy-component";
import { useSpinDelay } from "@/lib/use-spin-delay";

export interface PlotInViewProps<P extends object> {
	/** What draws in the box, from `plots.ts`. */
	plot: LazyComponent<P>;
	plotProps: P;
	/** The height of the chart, such as `h-16`. The box has it before the chart draws. */
	className: string;
}

/**
 * A chart that loads its drawing code, and the chart library with it, when it first comes into view.
 * The box keeps the height of the chart from the start, so nothing around it moves.
 *
 * Screen readers skip it. Give the same values in text or a table beside it.
 */
export function PlotInView<P extends object>({ plot, plotProps, className }: PlotInViewProps<P>) {
	const [seen, setSeen] = useState(false);
	const observe = (box: HTMLDivElement) => {
		const observer = new IntersectionObserver((entries) => {
			if (entries.some(({ isIntersecting }) => isIntersecting)) {
				setSeen(true);
			}
		});
		observer.observe(box);
		return () => observer.disconnect();
	};
	return (
		<div
			aria-hidden
			data-slot="plot"
			ref={seen ? undefined : observe}
			className={cn("w-full min-w-0", className)}
		>
			{seen && (
				<PlotBoundary>
					<LoadedPlot plot={plot} plotProps={plotProps} />
				</PlotBoundary>
			)}
		</div>
	);
}

function LoadedPlot<P extends object>({
	plot,
	plotProps,
}: Pick<PlotInViewProps<P>, "plot" | "plotProps">) {
	const Plot = useLazyComponent(plot);
	return <Plot {...plotProps} />;
}

/** React keeps a failed lazy load, so a retry could not help. The words beside the chart stay. */
function PlotBoundary({ children }: { children: ReactNode }) {
	return (
		<CatchBoundary
			getResetKey={() => "plot"}
			errorComponent={() => (
				<p className="text-xs text-muted-foreground">We could not load the chart</p>
			)}
		>
			<Suspense fallback={<PlotLoading />}>{children}</Suspense>
		</CatchBoundary>
	);
}

/** Nothing for the first second, so a fast load does not flash a placeholder. */
function PlotLoading() {
	const visible = useSpinDelay(true, { delay: 1000, minDuration: 0, ssr: false });
	return visible && <Skeleton className="size-full" />;
}
