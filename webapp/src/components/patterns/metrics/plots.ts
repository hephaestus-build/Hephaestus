import { lazyComponent } from "@/lib/lazy-component";

import type { CountPlotProps, SeriesPlotProps } from "./bar-chart";

/** One count per bucket on a scale of its own, each in a track. Draw it with `PlotInView`. */
export const countPlot = lazyComponent<CountPlotProps>(async () => {
	const charts = await import("./bar-chart");
	return charts.CountPlot;
});

/** One series on a scale that its caller sets. Draw it with `PlotInView`. */
export const seriesPlot = lazyComponent<SeriesPlotProps>(async () => {
	const charts = await import("./bar-chart");
	return charts.SeriesPlot;
});
