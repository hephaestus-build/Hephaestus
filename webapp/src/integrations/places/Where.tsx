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

// A small picture gives its tool's mark room beside it: on the picture, the mark would hide the initials.
// The mark names its size as a class, because a button around the picture sizes each unsized icon.
const PICTURE = {
	sm: { box: "h-6 w-8", face: "size-6", icon: 16, mark: "size-3", corner: "end-0 -bottom-1.5" },
	default: {
		box: "size-8",
		face: "size-8",
		icon: 24,
		mark: "size-4",
		corner: "-end-1.5 -bottom-1",
	},
	lg: { box: "size-10", face: "size-10", icon: 32, mark: "size-4", corner: "-end-1.5 -bottom-1" },
} as const;

/**
 * The picture of an organization, group, team or other structure: its own image or initials with the tool's mark on the corner, or the
 * icon of its kind. The box has one width per size, so that the names after it line up.
 */
export function StructurePicture({
	structure: place,
	size = "sm",
}: {
	structure: Pick<WherePlace, "name" | "icon" | "mark" | "avatarUrl">;
	size?: "sm" | "default" | "lg";
}) {
	const Mark = place.mark;
	const { box, face, icon, mark, corner } = PICTURE[size];
	return (
		<span className={cn("relative inline-flex shrink-0 items-center", box)} aria-hidden>
			{place.avatarUrl === undefined && !Mark ? (
				<span className={cn("inline-flex items-center justify-center", face)}>
					<place.icon size={icon} />
				</span>
			) : (
				<Avatar size={size} shape="square">
					<AvatarImage src={place.avatarUrl} alt="" />
					<AvatarFallback>{getInitials(place.name)}</AvatarFallback>
				</Avatar>
			)}
			{Mark && (
				<span
					className={cn(
						"absolute inline-flex rounded-full bg-background ring-2 ring-background",
						corner,
					)}
				>
					<Mark className={mark} aria-hidden />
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
						<StructurePicture structure={place} />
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
				All connections
			</Toggle>
			{single && single.children !== undefined && (
				<Toggle
					className="w-full justify-start"
					size="sm"
					pressed={value === single.key}
					onPressedChange={() => choose(single.key)}
				>
					<StructurePicture structure={single} />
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
						{selected?.name ?? (value === undefined ? "All connections" : "Unavailable")}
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
