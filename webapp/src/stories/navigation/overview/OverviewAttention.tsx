import { CircleCheck, CircleX, ClipboardCheck, TriangleAlert } from "lucide-react";
import type { ReactNode } from "react";

import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemMedia,
	ItemTitle,
} from "@/components/ui/item";
import { andList } from "@/lib/text";

import { RelativeTime } from "@/components/patterns/content/RelativeTime";

interface AttentionRow {
	id: string;
	title: ReactNode;
	detail?: ReactNode;
	action?: ReactNode;
	warning?: boolean;
}

export function OverviewAttention({
	faults,
	decisions,
	unchecked,
	checkedAt,
	refreshFailed,
	retrying,
	onRetry,
	statusNote,
	allClear = true,
}: {
	faults: readonly AttentionRow[];
	decisions?: readonly Omit<AttentionRow, "warning">[];
	unchecked: readonly string[];
	checkedAt: Date | string;
	refreshFailed?: boolean;
	retrying?: boolean;
	onRetry: () => void;
	statusNote?: ReactNode;
	allClear?: boolean;
}) {
	const retry = (
		<Button variant="outline" size="sm" onClick={onRetry} pending={retrying}>
			Refresh overview
		</Button>
	);
	return (
		<div className="grid gap-3" role="region" aria-label="Needs your attention">
			{refreshFailed === true && (
				<Alert variant="warning">
					<AlertTitle>Hephaestus could not refresh the overview</AlertTitle>
					<AlertDescription>
						Last checked <RelativeTime value={checkedAt} />
					</AlertDescription>
					<AlertDescription>{retry}</AlertDescription>
				</Alert>
			)}
			{(faults.length > 0 || (decisions?.length ?? 0) > 0) && (
				<ItemGroup variant="outline" render={<ul />} className="overflow-hidden">
					{faults.map(({ id, title, action, detail, warning }) => (
						<li key={id} className={warning === true ? "bg-warning/5" : "bg-destructive/5"}>
							<Item variant="row">
								<ItemMedia className={warning === true ? "text-warning" : "text-destructive"}>
									{warning === true ? <TriangleAlert aria-hidden /> : <CircleX aria-hidden />}
								</ItemMedia>
								<ItemContent>
									<ItemTitle>{title}</ItemTitle>
									{detail != null && <ItemDescription>{detail}</ItemDescription>}
								</ItemContent>
								{action != null && <ItemActions>{action}</ItemActions>}
							</Item>
						</li>
					))}
					{decisions?.map(({ id, title, detail, action }) => (
						<Item key={id} render={<li />} variant="row">
							<ItemMedia className="text-muted-foreground">
								<ClipboardCheck aria-hidden />
							</ItemMedia>
							<ItemContent>
								<ItemTitle>{title}</ItemTitle>
								{detail != null && <ItemDescription>{detail}</ItemDescription>}
							</ItemContent>
							{action != null && <ItemActions>{action}</ItemActions>}
						</Item>
					))}
				</ItemGroup>
			)}
			{unchecked.length > 0 && (
				<Alert variant="warning">
					<AlertTitle>Hephaestus could not check {andList.format(unchecked)}</AlertTitle>
					{refreshFailed !== true && <AlertDescription>{retry}</AlertDescription>}
				</Alert>
			)}
			{allClear &&
				(decisions?.length ?? 0) === 0 &&
				unchecked.length === 0 &&
				faults.length === 0 &&
				refreshFailed !== true && (
					<Alert>
						<CircleCheck aria-hidden />
						<AlertTitle>No admin action needed</AlertTitle>
						<AlertDescription>
							Checked <RelativeTime value={checkedAt} />
						</AlertDescription>
					</Alert>
				)}
			{statusNote != null && <p className="text-sm font-medium empty:hidden">{statusNote}</p>}
		</div>
	);
}
