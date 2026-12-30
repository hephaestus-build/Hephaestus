import { cn } from "cn";
import { ChevronDownIcon, ChevronRightIcon, LayersIcon, XIcon } from "lucide-react";
import { useState } from "react";
import type { Glyph } from "@/components/patterns/status/status-def";
import { Avatar, AvatarImage, AvatarFallback } from "@/components/ui/avatar";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";
import {
	Drawer,
	DrawerBody,
	DrawerClose,
	DrawerContent,
	DrawerHeader,
	DrawerTitle,
	DrawerTrigger,
} from "@/components/ui/drawer";
import { Toggle } from "@/components/ui/toggle";
import { getInitials } from "@/lib/avatar";

export interface WherePlace {
	key: string;
	name: string;
	icon: Glyph;
	mark?: Glyph;
	avatarUrl?: string;
	children?: readonly WherePlace[];
}

export interface WhereProps {
	places: readonly WherePlace[];
	value?: string;
	onChange: (key?: string) => void;
}

function findPlace(places: readonly WherePlace[], key?: string): WherePlace | undefined {
	if (key === undefined) {
		return;
	}
	for (const place of places) {
		if (place.key === key) {
			return place;
		}
		const child = place.children && findPlace(place.children, key);
		if (child) {
			return child;
		}
	}
	return undefined;
}

export function PlacePicture({
	place,
	size = "sm",
}: {
	place: WherePlace;
	size?: "sm" | "default" | "lg";
}) {
	const Mark = place.mark;
	if (place.avatarUrl === undefined && !Mark) {
		return <place.icon size={{ sm: 16, default: 24, lg: 32 }[size]} aria-hidden />;
	}
	return (
		<span className="relative inline-flex shrink-0" aria-hidden>
			<Avatar size={size} shape="square">
				<AvatarImage src={place.avatarUrl} alt="" />
				<AvatarFallback>{getInitials(place.name)}</AvatarFallback>
			</Avatar>
			{Mark && (
				<span
					className={cn(
						"absolute -end-1 -bottom-0.5 rounded-full bg-background p-px",
						size !== "sm" && "-end-1.5",
					)}
				>
					<Mark size={size === "sm" ? 12 : 16} aria-hidden />
				</span>
			)}
		</span>
	);
}

function Branch({ place, value, onChange }: Omit<WhereProps, "places"> & { place: WherePlace }) {
	const [expanded, setExpanded] = useState<boolean>();
	const children = place.children ?? [];
	const open = expanded ?? (place.key === value || findPlace(children, value) !== undefined);

	return (
		<li>
			<Collapsible open={open} onOpenChange={setExpanded}>
				<div className="flex items-center gap-0.5">
					<Toggle
						size="sm"
						className="min-w-0 flex-1 justify-start text-start"
						pressed={value === place.key}
						onPressedChange={() => {
							onChange(place.key);
							setExpanded(true);
						}}
					>
						<PlacePicture place={place} />
						<span className="ms-1 min-w-0 truncate" title={place.name}>
							{place.name}
						</span>
					</Toggle>
					{children.length > 0 && (
						<CollapsibleTrigger
							render={<Button size="icon-sm" variant="ghost" />}
							aria-label={`${open ? "Collapse" : "Expand"} ${place.name}`}
						>
							{open ? <ChevronDownIcon /> : <ChevronRightIcon />}
						</CollapsibleTrigger>
					)}
				</div>
				{children.length > 0 && (
					<CollapsibleContent>
						<ul className="ms-3 space-y-0.5 border-s ps-1">
							{children.map((child) => (
								<Branch key={child.key} place={child} value={value} onChange={onChange} />
							))}
						</ul>
					</CollapsibleContent>
				)}
			</Collapsible>
		</li>
	);
}

/** The parent grid sets @container/where. Narrow layouts open the same choices in a sheet. */
export function Where({ places, value, onChange }: WhereProps) {
	const [shown, setShown] = useState(false);
	const selected = findPlace(places, value);
	const first = places[0];
	const single = places.length === 1 ? first : undefined;
	const roots = single?.children ?? places;
	function choose(key?: string) {
		setShown(false);
		onChange(key);
	}
	const tree = (
		<nav aria-label="Filters" className="min-w-0 space-y-1">
			<Toggle
				size="sm"
				className="w-full justify-start"
				pressed={value === undefined}
				onPressedChange={() => choose()}
			>
				<LayersIcon />
				Everything
			</Toggle>
			{single && single.children !== undefined && (
				<Toggle
					className="w-full justify-start"
					size="sm"
					pressed={value === single.key}
					onPressedChange={() => choose(single.key)}
				>
					<PlacePicture place={single} />
					{single.name}
				</Toggle>
			)}
			<ul className={cn("space-y-0.5", single && "ms-2 border-s ps-1")}>
				{roots.map((place) => (
					<Branch key={place.key} place={place} value={value} onChange={choose} />
				))}
			</ul>
		</nav>
	);
	return (
		<>
			<div className="hidden min-w-0 space-y-2 @3xl/where:block">
				<div className="px-2 text-xs font-medium text-muted-foreground">Filters</div>
				{tree}
			</div>
			<Drawer open={shown} onOpenChange={setShown}>
				<DrawerTrigger
					render={
						<Button variant="outline" className="min-w-0 justify-between @3xl/where:hidden" />
					}
				>
					<span className="truncate">
						{selected?.name ?? (value === undefined ? "Everything" : "Unavailable")}
					</span>
					<ChevronDownIcon />
				</DrawerTrigger>
				<DrawerContent>
					<DrawerHeader className="flex-row items-center justify-between">
						<DrawerTitle>Filters</DrawerTitle>
						<DrawerClose render={<Button size="icon-sm" variant="ghost" aria-label="Close" />}>
							<XIcon />
						</DrawerClose>
					</DrawerHeader>
					<DrawerBody>{tree}</DrawerBody>
				</DrawerContent>
			</Drawer>
		</>
	);
}
