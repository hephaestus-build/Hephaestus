import { ChevronLeft, XIcon } from "lucide-react";
import type { ReactNode } from "react";

import { Button } from "@/components/ui/button";
import { DrawerClose, DrawerHeader } from "@/components/ui/drawer";

import { DetailPath, type LevelPath } from "./DetailPath";

export interface DetailDrawerHeaderProps {
	nested?: boolean;
	path: LevelPath;
	current: string;
	children: ReactNode;
}

/** Keep the dismiss action and the path together above the record, even when its title wraps. */
export function DetailDrawerHeader({
	nested = false,
	path,
	current,
	children,
}: DetailDrawerHeaderProps) {
	return (
		<DrawerHeader className="gap-2">
			<div className="flex items-center gap-2">
				<DrawerClose
					data-tour-slot="level-close"
					render={<Button variant="ghost" size="icon-sm" />}
				>
					{nested ? <ChevronLeft className="rtl:rotate-180" /> : <XIcon />}
					<span className="sr-only">{nested ? "Back" : "Close"}</span>
				</DrawerClose>
				<DetailPath {...path} current={current} />
			</div>
			{children}
		</DrawerHeader>
	);
}
