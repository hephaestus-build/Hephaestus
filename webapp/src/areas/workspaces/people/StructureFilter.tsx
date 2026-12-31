import { cn } from "cn";
import { ChevronDownIcon, ChevronRightIcon, LayersIcon, XIcon } from "lucide-react";
import { useState } from "react";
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
import { StructurePicture, type PicturedStructure } from "@/integrations/levels/StructurePicture";

/** One organization, team or group in the filter, with what it holds. */
export interface FilterStructure extends PicturedStructure {
	key: string;
	children?: readonly FilterStructure[];
}

export interface StructureFilterProps {
	structures: readonly FilterStructure[];
	value?: string;
	onChange: (key?: string) => void;
}

function findStructure(
	structures: readonly FilterStructure[],
	key?: string,
): FilterStructure | undefined {
	if (key === undefined) {
		return;
	}
	for (const structure of structures) {
		if (structure.key === key) {
			return structure;
		}
		const child = structure.children && findStructure(structure.children, key);
		if (child) {
			return child;
		}
	}
	return undefined;
}

function Branch({
	structure,
	value,
	onChange,
}: Omit<StructureFilterProps, "structures"> & { structure: FilterStructure }) {
	const [expanded, setExpanded] = useState<boolean>();
	const children = structure.children ?? [];
	const open =
		expanded ?? (structure.key === value || findStructure(children, value) !== undefined);

	return (
		<li>
			<Collapsible open={open} onOpenChange={setExpanded}>
				<div className="flex items-center gap-0.5">
					<Toggle
						size="sm"
						className="min-w-0 flex-1 justify-start text-start"
						pressed={value === structure.key}
						onPressedChange={() => {
							onChange(structure.key);
							setExpanded(true);
						}}
					>
						<StructurePicture structure={structure} />
						<span className="ms-1 min-w-0 truncate" title={structure.name}>
							{structure.name}
						</span>
					</Toggle>
					{children.length > 0 && (
						<CollapsibleTrigger
							render={<Button size="icon-sm" variant="ghost" />}
							aria-label={`${open ? "Collapse" : "Expand"} ${structure.name}`}
						>
							{open ? <ChevronDownIcon /> : <ChevronRightIcon />}
						</CollapsibleTrigger>
					)}
				</div>
				{children.length > 0 && (
					<CollapsibleContent>
						<ul className="ms-3 space-y-0.5 border-s ps-1">
							{children.map((child) => (
								<Branch key={child.key} structure={child} value={value} onChange={onChange} />
							))}
						</ul>
					</CollapsibleContent>
				)}
			</Collapsible>
		</li>
	);
}

/** The parent grid sets @container/where. Narrow layouts open the same choices in a sheet. */
export function StructureFilter({ structures, value, onChange }: StructureFilterProps) {
	const [shown, setShown] = useState(false);
	const selected = findStructure(structures, value);
	const first = structures[0];
	const single = structures.length === 1 ? first : undefined;
	const roots = single?.children ?? structures;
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
				{roots.map((structure) => (
					<Branch key={structure.key} structure={structure} value={value} onChange={choose} />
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
