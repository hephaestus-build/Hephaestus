import {
	ChevronRight,
	CircleCheck,
	CircleX,
	ClipboardCheck,
	type LucideIcon,
	TriangleAlert,
} from "lucide-react";
import type { ReactElement, ReactNode } from "react";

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
import { Section } from "./Section";

interface SetupStep {
	id: string;
	label: ReactNode;
	done?: boolean;
	action?: ReactNode;
}

export function OverviewSetup({
	title = "Get started",
	steps,
	onHide,
}: {
	title?: string;
	steps: readonly SetupStep[];
	onHide?: () => void;
}) {
	if (steps.every(({ done }) => done === true)) {
		return null;
	}
	return (
		<Section
			title={title}
			actions={
				onHide && (
					<Button variant="ghost" size="sm" onClick={onHide}>
						Hide
					</Button>
				)
			}
		>
			<ItemGroup variant="outline" render={<ol />}>
				{steps.map(({ id, label, done, action }, index) => (
					<Item key={id} render={<li />} variant="row">
						<ItemMedia className="text-muted-foreground">
							{done === true ? (
								<CircleCheck size={16} aria-label="Done" />
							) : (
								<span aria-hidden>{index + 1}</span>
							)}
						</ItemMedia>
						<ItemContent>
							<ItemTitle>{label}</ItemTitle>
						</ItemContent>
						{action != null && action !== false && <ItemActions>{action}</ItemActions>}
					</Item>
				))}
			</ItemGroup>
		</Section>
	);
}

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

export function OverviewDecisions({ children }: { children: ReactNode }) {
	return <Section title="Pending decisions">{children}</Section>;
}

export function OverviewStatus({
	rows,
	title = "Current status",
}: {
	title?: string;
	rows: readonly {
		id: string;
		label: ReactNode;
		value: ReactNode;
		icon?: LucideIcon;
		link?: ReactElement;
		status?: ReactNode;
	}[];
}) {
	return (
		<Section title={<span className="inline-flex min-h-8 items-center">{title}</span>}>
			<ItemGroup variant="outline" render={<ul />}>
				{rows.map(({ id, label, value, icon: Icon, link, status }) => (
					<li key={id}>
						<Item render={link} variant="row">
							{Icon && (
								<ItemMedia className="text-muted-foreground">
									<Icon aria-hidden />
								</ItemMedia>
							)}
							<ItemContent>
								<ItemTitle>{label}</ItemTitle>
								<ItemDescription>{value}</ItemDescription>
							</ItemContent>
							{(status != null || link != null) && (
								<ItemActions className="shrink-0 flex-nowrap">
									{status}
									{link && <ChevronRight className="size-4 text-muted-foreground" aria-hidden />}
								</ItemActions>
							)}
						</Item>
					</li>
				))}
			</ItemGroup>
		</Section>
	);
}
