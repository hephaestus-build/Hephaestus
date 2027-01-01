import type { ReactElement } from "react";
import type { FigmaFilePage } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";

interface Props {
	state: PanelState<Pick<FigmaFilePage, "parts" | "gap" | "image">>;
	partLink?: (anchor: string) => ReactElement;
	history?: {
		before: string[];
		onEarlier: (id: string) => void;
		onNewer: () => void;
	};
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

export function FileContent({ state, partLink, history }: Props) {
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
	const last = state.parts.at(-1)?.place;
	const earlier =
		history !== undefined &&
		state.gap === "INCOMPLETE" &&
		last !== undefined &&
		/^\d{1,30}$/u.test(last) &&
		!history.before.includes(last);
	const picture = state.image;
	const text = state.parts.filter((part) => part.kind !== "IMAGE");
	return (
		<div className="grid min-w-0 gap-4" data-agent-hidden>
			{picture && (picture.mimeType === "image/png" || picture.mimeType === "image/jpeg") && (
				<img
					className="mx-auto max-h-[60vh] max-w-full rounded-lg border object-contain"
					src={`data:${picture.mimeType};base64,${picture.data}`}
					alt={text[0]?.content.trim() ?? "Figma frame"}
				/>
			)}
			{state.gap && !earlier && (
				<Alert variant="warning">
					<AlertTitle>
						{text.length === 0 ? "Couldn’t open this part" : "Some details are unavailable"}
					</AlertTitle>
					<AlertDescription>{gapText(state.gap)}</AlertDescription>
				</Alert>
			)}
			{!state.gap && state.parts.length === 0 && (
				<p className="text-sm text-muted-foreground">
					{(history?.before.length ?? 0) > 0 ? "No earlier versions." : "Nothing here yet."}
				</p>
			)}
			<ul className="grid min-w-0 gap-2 text-sm">
				{text.map((part) => (
					<li className="wrap-anywhere whitespace-pre-wrap" key={part.place}>
						{partLink && part.kind === "FRAME" ? (
							<InlineLink render={partLink(part.place)}>{part.content}</InlineLink>
						) : (
							part.content
						)}
					</li>
				))}
			</ul>
			{history && (earlier || history.before.length > 0) && (
				<div className="flex flex-wrap gap-2">
					{history.before.length > 0 && (
						<Button variant="outline" size="sm" onClick={history.onNewer}>
							Show newer versions
						</Button>
					)}
					{earlier && (
						<Button variant="outline" size="sm" onClick={() => history.onEarlier(last)}>
							Show earlier versions
						</Button>
					)}
				</div>
			)}
		</div>
	);
}
