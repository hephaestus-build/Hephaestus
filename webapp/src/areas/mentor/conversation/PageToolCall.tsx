import { CircleAlertIcon, ScanTextIcon } from "lucide-react";

import { Marker, MarkerContent, MarkerIcon } from "@/components/ui/marker";
import { formatNumber } from "@/lib/numbers";

/**
 * One read of the page that a question carried (ADR 0170 decision 6): `snapshot` reads the page as
 * it shows, and `query` also reads its closed tabs and sections.
 */
export interface PageToolCallProps {
	tool: "snapshot" | "query";
	state: { status: "running" } | { status: "read"; controls: number } | { status: "failed" };
}

function controls(count: number): string {
	return count === 1 ? "1 control" : `${formatNumber(count)} controls`;
}

function sentence({ tool, state }: PageToolCallProps): string {
	const place = tool === "snapshot" ? "this page" : "this page and its closed sections";
	switch (state.status) {
		case "running": {
			return `Reading ${place}…`;
		}
		case "read": {
			return `Read ${place}: ${controls(state.controls)}`;
		}
		case "failed": {
			return `Could not read ${place}`;
		}
	}
}

/**
 * What Hephaestus read from the page, as one line in its answer. The person sees each read: the page
 * tools read only a page that the question carried, and never in the background.
 */
export function PageToolCall(props: PageToolCallProps) {
	const failed = props.state.status === "failed";
	return (
		<Marker data-slot="page-tool-call">
			<MarkerIcon>
				{failed ? (
					<CircleAlertIcon aria-hidden className="text-destructive" />
				) : (
					<ScanTextIcon aria-hidden />
				)}
			</MarkerIcon>
			<MarkerContent>{sentence(props)}</MarkerContent>
		</Marker>
	);
}
