import type { ReactElement } from "react";
import type { FigmaFilePage } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { InlineLink } from "@/components/ui/inline-link";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { formatDateTime } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";

import { depths, opensAlone, partText } from "./file-parts";

interface Props {
	state: PanelState<Pick<FigmaFilePage, "parts" | "versions" | "gap" | "image">>;
	/** Links a frame by its node. Without it, the frames are plain text. */
	partLink?: (node: string) => ReactElement;
}

function gapText(reason: string) {
	switch (reason) {
		case "TOO_LARGE": {
			return "This part is too large to open here. Open a smaller frame in Figma.";
		}
		case "INCOMPLETE": {
			return "Open Figma to see the rest.";
		}
		case "REFUSED": {
			return "Check your access to this file in Figma.";
		}
		default: {
			return "Check the link or try again later. This frame may have been removed.";
		}
	}
}

export function FileContent({ state, partLink }: Props) {
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Opening Figma…">
				<Skeleton className="h-48 w-full" />
			</LoadingRegion>
		);
	}
	if (state.status === "error") {
		return <QueryErrorAlert title="Couldn’t open this part of the design" {...state} />;
	}
	const picture = state.image;
	const text = state.parts.filter((part) => part.format !== "IMAGE");
	const depth = depths(text);
	const title = text[0]?.content.trim();
	const versions = state.versions ?? [];
	const empty = text.length === 0 && versions.length === 0;
	return (
		<div className="grid min-w-0 gap-4" data-agent-hidden>
			{picture && (picture.mimeType === "image/png" || picture.mimeType === "image/jpeg") && (
				<img
					className="mx-auto max-h-[60vh] max-w-full rounded-lg border object-contain"
					src={`data:${picture.mimeType};base64,${picture.data}`}
					alt={hasText(title) ? title : "Figma frame"}
				/>
			)}
			{state.gap && (
				<Alert variant="warning">
					<AlertTitle>
						{empty ? "Couldn’t open this part" : "Some details are unavailable"}
					</AlertTitle>
					<AlertDescription>{gapText(state.gap)}</AlertDescription>
				</Alert>
			)}
			{!state.gap && empty && <p className="text-sm text-muted-foreground">Nothing here yet.</p>}
			<ul className="grid min-w-0 gap-2 text-sm">
				{text.map((part) => (
					<li className="wrap-anywhere whitespace-pre-wrap" key={part.partKey}>
						{"  ".repeat(depth.get(part.partKey) ?? 0)}
						{partLink && opensAlone(part) ? (
							<InlineLink render={partLink(part.partKey)}>{partText(part)}</InlineLink>
						) : (
							partText(part)
						)}
					</li>
				))}
				{versions.map((version) => (
					<li className="wrap-anywhere" key={version.id}>
						{[version.name, version.savedBy, version.time && formatDateTime(version.time)]
							.filter(hasText)
							.join(" · ") || version.id}
					</li>
				))}
			</ul>
		</div>
	);
}
